package dev.sharedledger.sync

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import dev.sharedledger.presentation.slices
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule as TestRule
import org.junit.Test
import org.junit.runner.RunWith
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class DeletionSyncTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    @get:TestRule val migration = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), LedgerDatabase::class.java)

    @Test fun offlineLegacyDeletionSurvivesRestartAndRejectionThenWinsOverConcurrentEdits() = runBlocking {
        val server = Server()
        val databaseName = "pending-delete-${id()}"
        Client(server, EDITOR, Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()).use { editor ->
            fun owner() = Client(server, OWNER, Room.databaseBuilder(context, LedgerDatabase::class.java, databaseName).build())
            try {
                owner().use { first ->
                    assertTrue(first.sync.synchronize())
                    assertTrue(editor.sync.synchronize())
                    assertEquals(BigDecimal("21.5"), first.usdBalance())
                    assertEquals(BigDecimal("2500"), editor.totals().expenses)
                    assertEquals(BigDecimal("2500"), editor.groups().single().totals.expenses)
                    assertEquals(BigDecimal("2500"), editor.expenseSlices().single().amount)
                    assertEquals(2, editor.groups().single().entries.size)
                    val entry = checkNotNull(first.dao.entry(EXPENSE))
                    val legacy = entry.copy(accountRateDate = null)
                    first.dao.put(legacy)
                    first.repo.deleteEntry(legacy)
                    val pending = checkNotNull(first.dao.pending("entry", EXPENSE))
                    first.repo.deleteEntry(legacy)
                    assertEquals(pending, first.dao.pending("entry", EXPENSE))
                    assertNull(pending.payload()?.string("accountRateDate"))
                    assertNotNull(pending.payload()?.string("accountAmount"))
                    assertTrue(first.dao.entriesFlow(BUDGET).first().none { it.id == EXPENSE })
                    assertEquals(0, first.groups().single().totals.outgoing.count)
                    assertEquals(BigDecimal("43"), first.usdBalance())
                    server.offline.add(OWNER)
                    assertFalse(first.sync.synchronize())
                    assertEquals(pending, first.dao.pending("entry", EXPENSE))
                }

                owner().use { restored ->
                    assertNotNull(restored.dao.entry(EXPENSE)?.deletedAt)
                    assertNotNull(restored.dao.lastSync(OWNER))
                    server.offline.clear()
                    server.reject.add(EXPENSE)
                    restored.repo.deleteEntry(checkNotNull(restored.dao.entry(INCOME)))
                    assertTrue(restored.sync.synchronize())
                    val failed = checkNotNull(restored.dao.pending("entry", EXPENSE))
                    assertEquals("CONSTRAINT", failed.failure)
                    assertTrue(restored.sync.status.value.text.contains("deletion"))
                    assertTrue(restored.dao.entriesFlow(BUDGET).first().isEmpty())
                    assertNotNull(server.body(INCOME).string("deletedAt"))
                    assertEquals(setOf("deletedAt"), server.writes.getValue(EXPENSE).single().keys)
                    assertTrue(restored.sync.synchronize())
                    assertEquals(1, server.writes.getValue(EXPENSE).size)
                    assertTrue(editor.sync.synchronize())
                    assertEquals(BigDecimal.ZERO, editor.totals().income)
                    assertEquals(BigDecimal("2500"), editor.totals().expenses)
                    assertEquals(listOf(EXPENSE), editor.groups().single().entries.map(Entry::id))

                    server.reject.clear()
                    editor.editExpense("Accepted edit")
                    assertTrue(editor.sync.synchronize())
                    editor.editExpense("Offline stale edit")
                    assertTrue(restored.sync.synchronize(retryFailed = true))
                    assertEquals("Up to date", restored.sync.status.value.text)
                    assertTrue(editor.sync.synchronize())
                    for (client in listOf(restored, editor)) {
                        assertTrue(client.dao.pending().isEmpty())
                        assertEquals("Accepted edit", client.dao.entry(EXPENSE)?.note)
                        assertNotNull(client.dao.entry(EXPENSE)?.deletedAt)
                        assertEquals(BigDecimal.ZERO, client.usdBalance())
                        assertEquals(BigDecimal.ZERO, client.totals().expenses)
                        assertTrue(client.groups().isEmpty())
                        assertTrue(client.expenseSlices().isEmpty())
                        assertNull(client.repo.bankRates.offer(BankPair(BUDGET, ACCOUNT, "RSD", "USD", EntryType.EXPENSE), DAY))
                    }
                    assertEquals(3, server.writes.getValue(EXPENSE).size)
                }
            } finally {
                context.deleteDatabase(databaseName)
            }
        }
    }

    @Test fun rejectedParentRetainsItsDependentWritesAndAnIndependentRecordCanSync() = runBlocking {
        val server = Server()
        Client(server, OWNER, Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()).use { client ->
            assertTrue(client.sync.synchronize())
            val account = Account(id(), BUDGET, "New account", "RSD")
            server.reject.add(account.id)
            client.repo.saveAccount(account)
            client.repo.saveEntry(BUDGET, EntryDraft(EntryType.EXPENSE, BigDecimal("20"), DAY, account.id, CATEGORY, "RSD"))
            val dependent = client.dao.entries(BUDGET).single { it.accountId == account.id }.id
            client.repo.deleteEntry(checkNotNull(client.dao.entry(INCOME)))
            assertTrue(client.sync.synchronize())
            assertEquals("CONSTRAINT", client.dao.pending("account", account.id)?.failure)
            assertNull(server.writes[dependent])
            assertNotNull(client.dao.pending("entry", dependent))
            assertNotNull(server.body(INCOME).string("deletedAt"))
            assertNull(client.dao.pending("entry", INCOME))
            server.reject.clear()
            assertTrue(client.sync.synchronize(retryFailed = true))
            assertTrue(client.dao.pending().isEmpty())
            assertEquals("20", server.body(dependent).string("amount"))
        }
    }

    @Test fun permissionLossHidesTheBudgetButRetainsTheOriginalPrincipalAndDeleteIntent() = runBlocking {
        val server = Server()
        Client(server, EDITOR, Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()).use { client ->
            assertTrue(client.sync.synchronize())
            client.repo.deleteEntry(checkNotNull(client.dao.entry(EXPENSE)))
            server.revoked.add(EDITOR)
            assertTrue(client.sync.synchronize())
            assertNull(client.dao.budget(BUDGET))
            val failed = checkNotNull(client.dao.pending("entry", EXPENSE))
            assertEquals("PERMISSION", failed.failure)
            assertEquals(EDITOR, failed.principal)
            assertTrue(failed.deletesEntry())
            assertNull(server.writes[EXPENSE])
            server.revoked.clear()
            assertTrue(client.sync.synchronize(retryFailed = true))
            assertNull(client.dao.pending("entry", EXPENSE))
            assertNotNull(client.dao.entry(EXPENSE)?.deletedAt)
            assertTrue(client.dao.entriesFlow(BUDGET).first().none { it.id == EXPENSE })
        }
    }

    @Test fun twoClientsCanReviewAnOfflineBalanceConflictAndSyncTheCorrectionAndDeletion() = runBlocking {
        val server = Server()
        val effective = DAY.atTime(12, 0).atZone(ZoneOffset.UTC)
        fun client(user: String) = Client(server, user, Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build())
        client(OWNER).use { owner ->
            client(EDITOR).use { editor ->
                assertTrue(owner.sync.synchronize())
                assertTrue(editor.sync.synchronize())
                server.offline.add(EDITOR)
                editor.repo.saveBalanceAdjustment(BUDGET, ACCOUNT, effective, "30".decimal(), "21.5".decimal(), "21.5".decimal(), "Register")
                val draft = editor.dao.adjustments(BUDGET).single()
                assertFalse(editor.sync.synchronize())
                assertEquals("30", editor.adjustedBalance())

                owner.repo.saveBalanceAdjustment(BUDGET, ACCOUNT, effective, "25".decimal(), "21.5".decimal(), "21.5".decimal(), "Statement")
                assertTrue(owner.sync.synchronize())
                server.offline.clear()
                assertTrue(editor.sync.synchronize())
                assertEquals("25", editor.adjustedBalance())
                val conflict = checkNotNull(editor.dao.pending("adjustment", draft.id))
                assertEquals(0L, conflict.remoteVersion)
                assertNull(editor.dao.adjustment(draft.id))

                editor.repo.saveBalanceAdjustment(BUDGET, ACCOUNT, effective, "30".decimal(), "25".decimal(), "25".decimal(),
                    draft.note, draft.id, conflict.operationId)
                assertTrue(editor.sync.synchronize())
                assertTrue(editor.sync.synchronize())
                assertTrue(owner.sync.synchronize())
                assertEquals("30", owner.adjustedBalance())
                assertEquals(2, server.writes.getValue(draft.id).size)
                val saved = checkNotNull(owner.dao.adjustment(draft.id))
                assertEquals(EDITOR, saved.creator)
                assertEquals("5", saved.amount)
                assertEquals("2500", owner.totals().expenses.storage())

                owner.repo.deleteBalanceAdjustment(saved)
                assertTrue(owner.sync.synchronize())
                assertTrue(editor.sync.synchronize())
                assertEquals("25", editor.adjustedBalance())
                assertNotNull(editor.dao.adjustment(saved.id)?.deletedAt)
            }
        }
    }

    @Test fun sharedPaymentEditsRecalculateForecastFromSyncedAmountsWithoutRevaluingEntries() = runBlocking {
        val server = Server()
        fun client(user: String) = Client(server, user, Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build())
        client(OWNER).use { owner ->
            client(EDITOR).use { editor ->
                assertTrue(owner.sync.synchronize())
                assertTrue(editor.sync.synchronize())
                val historic = editor.dao.entries(BUDGET)
                val first = DAY.plusMonths(3).withDayOfMonth(1)
                val month = first..first.plusDays(27)
                val schedule = PlannedPayment("Recurring USD charge", EntryType.EXPENSE, CATEGORY, "USD", "22.40",
                    first.toString(), frequency = Frequency.WEEKLY, interval = 2, end = month.endInclusive.toString())
                val payment = id()
                val day = DAY.toString()
                editor.dao.put(Rate("USD", "RSD", day, day, "107.92", "Fixture"))
                editor.dao.put(Rate("EUR", "RSD", day, day, "118", "Fixture"))
                val quotes = editor.rates.observeForecast("RSD", setOf("USD", "EUR"), DAY).first()

                suspend fun forecast(): PlannedCashFlow {
                    val plans = editor.repo.observe(BUDGET).first().plans.filter { it.kind == PlanKind.PAYMENT && it.deletedAt == null }
                    val occurrences = plans.flatMap { record ->
                        val planned = record.read<PlannedPayment>()
                        planned.occurrenceDates(month.start, month.endInclusive).map {
                            CashFlowOccurrence(planned.type, planned.currency, planned.amount.decimal(), paymentStatus(it, DAY, null))
                        }
                    }
                    return plannedCashFlow(occurrences, "RSD", quotes)
                }

                owner.planning.savePayment(BUDGET, payment, schedule, shared = true)
                assertTrue(owner.sync.synchronize())
                assertTrue(editor.sync.synchronize())
                val synced = forecast()
                assertEquals("44.8", synced.byCurrency.getValue("USD").expenses.storage())
                assertEquals("4834.816", synced.totals.expenses.storage())
                assertEquals(2, synced.remaining)

                owner.planning.savePayment(BUDGET, payment, schedule.copy(currency = "EUR", amount = "25"), shared = true)
                assertTrue(owner.sync.synchronize())
                assertTrue(editor.sync.synchronize())
                val edited = forecast()
                assertEquals(setOf("EUR"), edited.byCurrency.keys)
                assertEquals("5900", edited.totals.expenses.storage())

                owner.planning.deletePayment(BUDGET, payment, first, PaymentDeletion.SERIES)
                assertTrue(owner.sync.synchronize())
                assertTrue(editor.sync.synchronize())
                assertTrue(forecast().byCurrency.isEmpty())
                assertEquals(historic, editor.dao.entries(BUDGET))
            }
        }
    }

    @Test fun offlinePaymentDuplicateSyncsWithoutCopyingOccurrencesOrChangingTheOriginal() = runBlocking {
        val server = Server()
        Client(server, OWNER, Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()).use { owner ->
            Client(server, EDITOR, Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()).use { editor ->
                assertTrue(owner.sync.synchronize())
                assertTrue(editor.sync.synchronize())
                val originalId = id()
                val duplicateId = id()
                val today = DAY.plusDays(1)
                val members = setOf(OWNER, EDITOR)
                val reminder = PaymentReminder(true, listOf(0, 1), "15:10", "Europe/Belgrade",
                    ReminderRecipients.SELECTED, members)
                val payment = PlannedPayment("Insurance", EntryType.EXPENSE, CATEGORY, "USD", "22.40",
                    DAY.toString(), ACCOUNT, frequency = Frequency.MONTHLY, assignee = EDITOR, reminder = reminder)
                owner.planning.savePayment(BUDGET, originalId, payment, shared = true)
                owner.planning.skip(BUDGET, originalId, DAY, PaymentStatus.SKIPPED)
                assertTrue(owner.sync.synchronize())
                assertTrue(editor.sync.synchronize())
                val originalOccurrence = occurrenceId(originalId, DAY)
                val historical = editor.dao.entries(BUDGET)
                val copy = checkNotNull(editor.dao.plan(originalId)).read<PlannedPayment>().duplicateFrom(DAY, today, members)
                val editorBudget = checkNotNull(editor.dao.budget(BUDGET))
                editor.dao.put(editorBudget.copy(role = Role.VIEWER))
                assertTrue(runCatching { editor.planning.savePayment(BUDGET, duplicateId, copy.payment, true) }.isFailure)
                editor.dao.put(editorBudget)

                server.offline.add(EDITOR)
                editor.planning.savePayment(BUDGET, duplicateId, copy.payment, shared = true)
                assertFalse(editor.sync.synchronize())
                assertNotNull(editor.dao.pending("planning", duplicateId))
                assertNull(owner.dao.plan(duplicateId))

                server.offline.remove(EDITOR)
                assertTrue(editor.sync.synchronize())
                assertTrue(editor.sync.synchronize())
                assertTrue(owner.sync.synchronize())
                assertEquals(1, server.writes.getValue(duplicateId).size)
                for (client in listOf(owner, editor)) {
                    val saved = checkNotNull(client.dao.plan(duplicateId))
                    val copied = saved.read<PlannedPayment>()
                    assertEquals(EDITOR, saved.creator)
                    assertEquals(reminder, copied.reminders())
                    assertEquals(members, copied.reminderRecipientIds(copied.reminders(), saved.creator, members))
                    assertEquals(EDITOR, copied.assignee)
                    assertEquals(listOf(today, today.plusMonths(1)), copied.occurrenceDates(DAY, today.plusMonths(1)))
                    assertNull(client.dao.plan(occurrenceId(duplicateId, today)))
                    assertEquals(PaymentStatus.SKIPPED, client.dao.plan(originalOccurrence)?.read<PaymentOccurrence>()?.status)
                    assertEquals(OWNER, client.dao.plan(originalId)?.creator)
                    assertEquals(historical, client.dao.entries(BUDGET))
                }
            }
        }
    }

    @Test fun concurrentOfflineAllocationsRetainARejectedDraftAndHidePrivateGoalDetails() = runBlocking {
        val server = Server()
        fun client(user: String) = Client(server, user, Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build())
        client(OWNER).use { owner ->
            client(EDITOR).use { editor ->
                val privateGoal = id()
                val sharedGoal = id()
                val winning = id()
                val draft = id()
                assertTrue(owner.sync.synchronize())
                owner.planning.saveGoal(BUDGET, privateGoal, SavingsGoal("Private reserve", "100", "USD"), false)
                owner.planning.saveGoal(BUDGET, sharedGoal, SavingsGoal("Together", "100", "USD"), true)
                assertTrue(owner.sync.synchronize())
                assertTrue(editor.sync.synchronize())
                server.offline.add(EDITOR)
                editor.planning.saveAllocation(BUDGET, draft, sharedGoal, ACCOUNT, "15")
                owner.planning.saveAllocation(BUDGET, winning, privateGoal, ACCOUNT, "15")
                assertTrue(owner.sync.synchronize())
                assertFalse(editor.sync.synchronize())
                assertNotNull(editor.dao.plan(draft))
                server.offline.remove(EDITOR)
                assertTrue(editor.sync.synchronize())
                assertNull(editor.dao.plan(draft))
                assertNull(editor.dao.plan(winning))
                assertNull(editor.dao.plan(privateGoal))
                assertEquals("15", editor.dao.privateReservations(BUDGET).forBudget(requireNotNull(editor.dao.budget(BUDGET)))[ACCOUNT])
                val conflict = requireNotNull(editor.dao.pending("planning", draft))
                assertEquals(0L, conflict.remoteVersion)
                assertTrue(conflict.isGoalAllocation())
                editor.sync.resolve(conflict, false)
                assertNull(editor.dao.pending("planning", draft))
                assertTrue(runCatching { editor.planning.saveAllocation(BUDGET, id(), sharedGoal, ACCOUNT, "7") }.isFailure)
                assertEquals("21.5", editor.usdBalance().storage())
            }
        }
    }

    @Test fun twoSignedInClientsSyncIndividualShoppingItemsAndRevokeAccess() = runBlocking {
        val server = Server()
        Client(server, OWNER, Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()).use { owner ->
            Client(server, EDITOR, Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()).use { editor ->
                assertTrue(owner.sync.synchronize())
                assertTrue(editor.sync.synchronize())
                val ownerShop = Shopping(owner.repo)
                val editorShop = Shopping(editor.repo)
                val shared = id()
                val personal = id()
                ownerShop.saveList(BUDGET, shared, ShoppingList("Groceries"), true)
                ownerShop.saveList(BUDGET, personal, ShoppingList("Private supplies"), false)
                ownerShop.addProducts(BUDGET, shared, "Milk\nBread")
                ownerShop.addProducts(BUDGET, personal, "Tea")
                assertTrue(owner.sync.synchronize())
                assertTrue(owner.dao.pending().isEmpty())
                assertTrue(editor.sync.synchronize())
                val items = shoppingItems(editor.dao.planning(BUDGET), shared)
                assertEquals(listOf("Milk", "Bread"), items.map { it.second.name })
                assertNull(editor.dao.plan(personal))
                val milk = items.first().first.id
                val bread = items.last().first.id

                server.offline.add(EDITOR)
                editorShop.check(BUDGET, milk, true)
                assertFalse(editor.sync.synchronize())
                assertTrue(editor.dao.plan(milk)!!.read<ShoppingItem>().checked)
                assertFalse(owner.dao.plan(milk)!!.read<ShoppingItem>().checked)
                ownerShop.editItem(BUDGET, bread, "Sourdough", "1", "loaf", "")
                assertTrue(owner.sync.synchronize())
                server.offline.remove(EDITOR)
                assertTrue(editor.sync.synchronize())
                assertTrue(owner.sync.synchronize())
                assertTrue(owner.dao.plan(milk)!!.read<ShoppingItem>().checked)
                assertEquals("Sourdough", editor.dao.plan(bread)!!.read<ShoppingItem>().name)
                assertEquals(2, shoppingItems(owner.dao.planning(BUDGET), shared).size)

                editorShop.editItem(BUDGET, milk, "Whole milk", "", "", "")
                ownerShop.removeItem(BUDGET, milk)
                assertTrue(owner.sync.synchronize())
                assertTrue(editor.sync.synchronize())
                assertNotNull(editor.dao.plan(milk)?.deletedAt)
                assertTrue(editor.dao.pending().isEmpty())
                assertEquals(BigDecimal("21.5"), owner.usdBalance())

                server.revoked.add(EDITOR)
                assertTrue(editor.sync.synchronize())
                assertNull(editor.dao.budget(BUDGET))
                assertTrue(editor.dao.planning(BUDGET).isEmpty())
            }
        }
    }

    @Test fun shoppingReorderMergesWithOfflineChecksAndConvergesAcrossClients() = runBlocking {
        val server = Server()
        Client(server, OWNER, Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()).use { owner ->
            Client(server, EDITOR, Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()).use { editor ->
                assertTrue(owner.sync.synchronize())
                assertTrue(editor.sync.synchronize())
                val ownerShop = Shopping(owner.repo)
                val editorShop = Shopping(editor.repo)
                val list = id()
                ownerShop.saveList(BUDGET, list, ShoppingList("Groceries"), true)
                ownerShop.addProducts(BUDGET, list, "Milk\nBread\nApples\nCheese")
                assertTrue(owner.sync.synchronize())
                assertTrue(editor.sync.synchronize())
                val rows = shoppingItems(owner.dao.planning(BUDGET), list).associate { it.second.name to it.first.id }
                val milk = rows.getValue("Milk")
                val apples = rows.getValue("Apples")
                val cheese = rows.getValue("Cheese")
                server.offline.add(EDITOR)
                editorShop.check(BUDGET, apples, true)
                editorShop.reorder(BUDGET, list, cheese, milk, after = false, checked = false)
                assertFalse(editor.sync.synchronize())
                ownerShop.reorder(BUDGET, list, apples, milk, after = false, checked = false)
                assertTrue(owner.sync.synchronize())
                server.offline.remove(EDITOR)
                assertTrue(editor.sync.synchronize())
                assertTrue(owner.sync.synchronize())
                val left = shoppingItems(owner.dao.planning(BUDGET), list)
                val right = shoppingItems(editor.dao.planning(BUDGET), list)
                assertEquals(left.map { it.first.id }, right.map { it.first.id })
                assertEquals(rows.values.toSet(), left.map { it.first.id }.toSet())
                assertTrue(left.single { it.first.id == apples }.second.checked)
                assertTrue(right.single { it.first.id == apples }.second.checked)
                assertTrue(editor.dao.pending().isEmpty())
                editor.dao.put(requireNotNull(editor.dao.budget(BUDGET)).copy(role = Role.VIEWER))
                assertTrue(runCatching { editorShop.reorder(BUDGET, list, cheese, milk, false, false) }.isFailure)
            }
        }
    }

    @Test fun migrationScopesPreviouslyQueuedDeletionsWithoutChangingTheirPayload() {
        val body = """{"deletedAt":1795220000000,"accountAmount":"21.50"}"""
        val name = "outbox-upgrade"
        migration.createDatabase(name, 5).use {
            it.execSQL("INSERT INTO budgets (id,name,currency,type,icon,color,role,principal,createdAt,updatedAt) VALUES ('b','Shared','RSD','SHARED','wallet',1,'OWNER','owner',1,1)")
            it.execSQL("INSERT INTO outbox (kind,recordId,budgetId,operationId,body,baseVersion) VALUES ('entry','e','b','op',?,1)", arrayOf(body))
            it.execSQL("INSERT INTO remote_versions (kind,recordId,budgetId,version) VALUES ('snapshot','b','b',10),('entry','e','b',1)")
        }
        migration.runMigrationsAndValidate(name, 6, true, LedgerDatabase.MIGRATION_5_6).use {
            it.query("SELECT principal,body,failure,operationId FROM outbox").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(OWNER, cursor.getString(0))
                assertEquals(body, cursor.getString(1))
                assertTrue(cursor.isNull(2))
                assertEquals("op", cursor.getString(3))
            }
            it.query("SELECT kind,version FROM remote_versions").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("entry", cursor.getString(0))
                assertEquals(1, cursor.getInt(1))
                assertFalse(cursor.moveToNext())
            }
        }
    }

    @Test fun categoryTranslationsSyncAcrossOwnerDevicesWithoutChangingMembershipOrHistory() = runBlocking {
        val server = Server()
        fun client(user: String) = Client(server, user, Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build())
        client(OWNER).use { russian ->
            client(OWNER).use { serbian ->
                client(EDITOR).use { editor ->
                    assertTrue(russian.sync.synchronize())
                    val seed = checkNotNull(russian.dao.category(CATEGORY)).copy(defaultCategoryKey = "expense_groceries")
                    russian.repo.saveCategory(seed)
                    assertTrue(russian.sync.synchronize())
                    assertTrue(serbian.sync.synchronize())
                    assertTrue(editor.sync.synchronize())
                    assertEquals(2, editor.dao.categories(BUDGET).size)
                    val history = russian.dao.entries(BUDGET)

                    server.offline += OWNER
                    russian.repo.saveCategory(seed.copy(localizedNames = mapOf("ru" to "Продукты питания"),
                        localizedDescriptions = mapOf("ru" to "Еда для дома")))
                    serbian.repo.saveCategory(checkNotNull(serbian.dao.category(CATEGORY)).copy(
                        localizedNames = mapOf("sr" to "Hrana"), localizedDescriptions = mapOf("sr" to "Hrana za kuću")))
                    assertFalse(russian.sync.synchronize())
                    assertFalse(serbian.sync.synchronize())
                    server.offline -= OWNER

                    assertTrue(russian.sync.synchronize())
                    assertTrue(serbian.sync.synchronize())
                    assertTrue(serbian.sync.synchronize())
                    assertTrue(russian.sync.synchronize())
                    assertTrue(editor.sync.synchronize())
                    for (device in listOf(russian, serbian, editor)) {
                        val category = checkNotNull(device.dao.category(CATEGORY))
                        assertEquals("Продукты питания", category.displayName(CategoryLanguage.RU))
                        assertEquals("Hrana", category.displayName(CategoryLanguage.SR))
                        assertEquals("Еда для дома", category.description(CategoryLanguage.RU))
                        assertEquals("Hrana za kuću", category.description(CategoryLanguage.SR))
                        assertEquals("Groceries", category.displayName(CategoryLanguage.EN))
                        assertEquals(history, device.dao.entries(BUDGET))
                        assertEquals(2, device.dao.categories(BUDGET).size)
                    }
                    assertTrue(runCatching { editor.repo.saveCategory(seed) }.isFailure)
                    val budget = checkNotNull(editor.dao.budget(BUDGET))
                    editor.dao.put(budget.copy(role = Role.VIEWER))
                    assertTrue(runCatching { editor.repo.restoreMissingCategories(BUDGET, setOf("expense_tips")) }.isFailure)
                }
            }
        }
    }

    private class Client(server: Server, user: String, private val db: LedgerDatabase) : AutoCloseable {
        val rates = Rates(db, emptyList())
        val repo = LedgerRepository(db, rates)
        val planning = Planning(repo, rates)
        init { repo.principal.value = user }
        val dao = repo.dao
        private val api = CloudApi(server.http, "https://ledger.example.test", "fixture")
        private val auth = CloudAuth(api, object : AuthVault {
            override fun read() = Session(user, user, "refresh", Long.MAX_VALUE)
            override fun write(session: Session) = Unit
            override fun clear() = Unit
            override fun readValue(name: String): String? = null
            override fun writeValue(name: String, value: String) = Unit
            override fun clearValue(name: String) = Unit
        }, { repo.principal.value = it }, { error("Unexpected account purge") })
        val sync = SyncEngine(api, auth, repo) { }

        suspend fun usdBalance(): BigDecimal = accountBalance(checkNotNull(dao.account(ACCOUNT)), dao.entries(BUDGET)).value
        suspend fun adjustedBalance(): String =
            accountBalance(checkNotNull(dao.account(ACCOUNT)), repo.observe(BUDGET).first().accountEntries).value.storage()
        suspend fun totals(): Totals = totals(dao.entries(BUDGET), "RSD")
        suspend fun groups() = transactionGroups(dao.entriesFlow(BUDGET).first(), "RSD", Entry::date)
        suspend fun expenseSlices() = slices(dao.entriesFlow(BUDGET).first(), "RSD", EntryType.EXPENSE, dao.categories(BUDGET))
        suspend fun editExpense(note: String) =
            repo.saveEntry(BUDGET, EntryDraft(EntryType.EXPENSE, BigDecimal("2500"), DAY, ACCOUNT, CATEGORY, "RSD", note), EXPENSE)
        override fun close() = db.close()
    }

    private data class ServerRow(val kind: String, val body: JsonObject, val version: Long = 1, val operation: String? = null) {
        fun envelope() = buildJsonObject {
            put("kind", kind); put("body", body); put("version", version); operation?.let { put("operation", it) }
        }
    }

    private class Server {
        private var sequence = 1L
        private val members = ledgerJson.encodeToJsonElement(listOf(
            Member(BUDGET, OWNER, "Owner", Role.OWNER), Member(BUDGET, EDITOR, "Editor", Role.EDITOR)
        ))
        private val rows = listOf(
            row("budget", Budget(BUDGET, "Household", "RSD", BudgetType.SHARED, owner = OWNER)),
            row("account", Account(ACCOUNT, BUDGET, "USD card", "USD")),
            row("category", Category(CATEGORY, BUDGET, "Groceries", EntryType.EXPENSE, "cart", 1)),
            row("category", Category("salary", BUDGET, "Salary", EntryType.INCOME, "wallet", 1)),
            row("entry", Entry(EXPENSE, BUDGET, ACCOUNT, CATEGORY, EntryType.EXPENSE, "2500", "RSD", "USD", "RSD",
                DAY.toString(), accountAmount = "21.5", budgetAmount = "2500", accountRate = "0.0086",
                accountRateDate = DAY.toString(), accountRateSource = "Bank actual", budgetRate = "1",
                budgetRateDate = DAY.toString(), budgetRateSource = "Same currency",
                bankConversion = BankConversion(BankSource.BANK_ACTUAL, confirmedAt = 1795220000000))),
            row("entry", Entry(INCOME, BUDGET, ACCOUNT, "salary", EntryType.INCOME, "43", "USD", "USD", "RSD", DAY.toString(),
                accountAmount = "43", accountRate = "1", accountRateDate = DAY.toString(), accountRateSource = "Same currency"))
        ).associateByTo(linkedMapOf()) { it.body.string("id")!! }
        val offline = hashSetOf<String>()
        val reject = hashSetOf<String>()
        val revoked = hashSetOf<String>()
        val writes = mutableMapOf<String, MutableList<JsonObject>>()
        fun body(id: String) = rows.getValue(id).body

        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val user = request.header("Authorization")?.removePrefix("Bearer ")
            if (user in offline) throw java.io.IOException("Fixture offline")
            when (request.url.pathSegments.last()) {
                "ledger_manifest" -> reply(request, buildJsonArray {
                    if (user !in revoked) add(buildJsonObject {
                        put("id", BUDGET); put("seq", sequence); put("role", if (user == OWNER) "OWNER" else "EDITOR")
                    })
                })
                "ledger_snapshot" -> reply(request, buildJsonObject {
                    put("seq", sequence)
                    put("records", JsonArray(rows.values.filter { it.kind !in setOf("adjustment", "planning") }.map(ServerRow::envelope)))
                    put("adjustments", JsonArray(rows.values.filter { it.kind == "adjustment" }.map(ServerRow::envelope)))
                    val plans = rows.values.filter { it.kind == "planning" }
                    put("planning", JsonArray(plans.filter { it.body.string("shared") == "true" || it.body.string("creator") == user }
                        .map(ServerRow::envelope)))
                    put("privateGoalReservations", buildJsonObject {
                        plans.filter { it.body.string("shared") == "false" && it.body.string("creator") != user }
                            .mapNotNull { it.allocation() }.groupBy(GoalAllocation::accountId).forEach { (account, items) ->
                                put(account, items.fold(BigDecimal.ZERO) { total, item -> total + item.amount.decimal() }.storage())
                            }
                    })
                    put("members", members)
                })
                "ledger_apply" -> apply(request)
                else -> error("Unexpected RPC")
            }
        }.build()

        private fun apply(request: Request): Response {
            val buffer = Buffer()
            request.body!!.writeTo(buffer)
            val args = ledgerJson.parseToJsonElement(buffer.readUtf8()).jsonObject
            val id = args.string("p_id")!!
            val body = args.getValue("p_body").jsonObject
            writes.getOrPut(id, ::mutableListOf).add(body)
            if (id in reject) return reply(request, buildJsonObject {
                put("code", "23514")
                put("message", "new row for relation violates check constraint \"transactions_check2\"")
            }, 400)
            val old = rows[id]
            val deletes = body.string("deletedAt") != null
            val kind = args.string("p_kind")!!
            val allocation = ServerRow(kind, body).allocation()
            if (allocation != null && !deletes) {
                val reserved = rows.values.filter { it.body.string("id") != id }.mapNotNull { it.allocation() }
                    .filter { it.accountId == allocation.accountId }.fold(BigDecimal.ZERO) { total, item -> total + item.amount.decimal() }
                if (reserved + allocation.amount.decimal() > BigDecimal("21.5")) {
                    return reply(request, buildJsonObject {
                        put("status", "conflict")
                        put("version", old?.version ?: 0)
                        put("body", old?.body ?: JsonNull)
                    })
                }
            }
            if (kind == "adjustment" && !deletes) {
                val ordinary = rows.values.filter { it.kind == "entry" && it.body.string("deletedAt") == null }
                    .map { ledgerJson.decodeFromJsonElement<Entry>(it.body) }
                val adjustments = rows.values.filter { it.kind == "adjustment" }
                    .map { ledgerJson.decodeFromJsonElement<BalanceAdjustment>(it.body) }
                val account = ledgerJson.decodeFromJsonElement<Account>(rows.getValue(ACCOUNT).body)
                val expected = balanceForAdjustment(account, ordinary, adjustments, LocalDate.parse(body.string("date")!!),
                    body.getValue("effectiveAt").jsonPrimitive.long, id)
                if (expected.value.compareTo(body.string("balanceBefore")!!.decimal()) != 0 ||
                    expected.dayEnd.compareTo(body.string("expectedDayEnd")!!.decimal()) != 0) {
                    return reply(request, buildJsonObject {
                        put("status", "conflict")
                        put("version", old?.version ?: 0)
                        put("body", old?.body ?: JsonNull)
                    })
                }
            }
            val conflict = old != null && !deletes && (old.body.string("deletedAt") != null ||
                old.version != args.getValue("p_base").jsonPrimitive.long)
            val changed = if (conflict) checkNotNull(old) else {
                val saved = if (deletes) JsonObject(checkNotNull(old).body + body) else body
                ServerRow(kind, saved, (old?.version ?: 0) + 1, args.string("p_operation")).also {
                    sequence++
                    rows[id] = it
                }
            }
            return reply(request, JsonObject(changed.envelope() + ("status" to JsonPrimitive(if (conflict) "conflict" else "ok"))))
        }

        private fun ServerRow.allocation(): GoalAllocation? = body.string("payload")
            ?.takeIf { kind == "planning" && body.string("kind") == PlanKind.ALLOCATION && body.string("deletedAt") == null }
            ?.let(ledgerJson::decodeFromString)

        private fun reply(request: Request, json: JsonElement, status: Int = 200): Response =
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("Fixture")
                .body(json.toString().toResponseBody("application/json".toMediaType())).build()
    }

    private companion object {
        const val BUDGET = "household"
        const val OWNER = "owner"
        const val EDITOR = "editor"
        const val ACCOUNT = "card"
        const val CATEGORY = "groceries"
        const val EXPENSE = "purchase"
        const val INCOME = "income"
        val DAY: LocalDate = LocalDate.of(2026, 11, 20)
        inline fun <reified T> row(kind: String, value: T) = ServerRow(kind, ledgerJson.encodeToJsonElement(value).jsonObject)
    }
}
