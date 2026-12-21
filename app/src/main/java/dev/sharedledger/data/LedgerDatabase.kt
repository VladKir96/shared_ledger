package dev.sharedledger.data

import dev.sharedledger.domain.EntryType

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface LedgerDao {
    @Query("SELECT * FROM template_usage WHERE budgetId = :budget AND principal = :principal")
    fun templateUsage(budget: String, principal: String): Flow<List<TemplateUsage>>
    @Upsert suspend fun put(value: TemplateUsage)

    @Query("SELECT * FROM balance_adjustments WHERE budgetId = :budget")
    fun adjustmentsFlow(budget: String): Flow<List<BalanceAdjustment>>
    @Query("SELECT * FROM balance_adjustments WHERE budgetId = :budget")
    suspend fun adjustments(budget: String): List<BalanceAdjustment>
    @Query("SELECT * FROM balance_adjustments WHERE id = :id")
    suspend fun adjustment(id: String): BalanceAdjustment?
    @Query("DELETE FROM balance_adjustments WHERE id = :id")
    suspend fun removeAdjustment(id: String)
    @Upsert suspend fun put(value: BalanceAdjustment)
    @Query("SELECT * FROM outbox WHERE budgetId = :budget AND principal = :principal AND kind = 'adjustment' AND remoteVersion IS NOT NULL")
    fun adjustmentConflicts(budget: String, principal: String?): Flow<List<PendingChange>>

    @Query("SELECT * FROM planning_records WHERE budgetId = :budget ORDER BY createdAt, id")
    fun planningFlow(budget: String): Flow<List<PlanningRecord>>
    @Query("SELECT * FROM planning_records WHERE budgetId = :budget ORDER BY createdAt, id")
    suspend fun planning(budget: String): List<PlanningRecord>
    @Query("SELECT * FROM planning_records WHERE id = :id")
    suspend fun plan(id: String): PlanningRecord?
    @Query("DELETE FROM planning_records WHERE id = :id")
    suspend fun removePlan(id: String)
    @Query("SELECT * FROM private_goal_reservations WHERE budgetId = :budget")
    suspend fun privateReservations(budget: String): PrivateGoalReservations?
    @Query("SELECT * FROM private_goal_reservations WHERE budgetId = :budget")
    fun privateReservationsFlow(budget: String): Flow<PrivateGoalReservations?>
    @Upsert suspend fun put(value: PrivateGoalReservations)
    @Upsert suspend fun put(value: PlanningRecord)
    @Query("SELECT * FROM budgets WHERE deletedAt IS NULL AND (principal IS NULL OR principal = :principal) ORDER BY createdAt, id")
    fun budgets(principal: String?): Flow<List<Budget>>
    @Query("SELECT * FROM budgets WHERE id = :id")
    suspend fun budget(id: String): Budget?
    @Query("SELECT * FROM budgets WHERE principal = :principal")
    suspend fun protectedBudgets(principal: String): List<Budget>
    @Query("SELECT * FROM budgets WHERE deletedAt IS NULL AND principal IS NULL LIMIT 1")
    suspend fun localBudget(): Budget?
    @Query("SELECT * FROM budgets WHERE principal IS NULL")
    suspend fun localBudgets(): List<Budget>
    @Query("DELETE FROM rates")
    suspend fun clearRates()
    @Query("SELECT * FROM accounts WHERE budgetId = :budget ORDER BY `order`, name")
    fun accountsFlow(budget: String): Flow<List<Account>>
    @Query("SELECT * FROM accounts WHERE budgetId = :budget ORDER BY `order`, name")
    suspend fun accounts(budget: String): List<Account>
    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun account(id: String): Account?
    @Query("SELECT * FROM categories WHERE budgetId = :budget ORDER BY `order`, name")
    fun categoriesFlow(budget: String): Flow<List<Category>>
    @Query("SELECT * FROM categories WHERE budgetId = :budget ORDER BY `order`, name")
    suspend fun categories(budget: String): List<Category>
    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun category(id: String): Category?
    @Query("SELECT * FROM entries WHERE budgetId = :budget AND deletedAt IS NULL ORDER BY date DESC, createdAt DESC")
    fun entriesFlow(budget: String): Flow<List<Entry>>
    @Query("SELECT * FROM entries WHERE budgetId = :budget ORDER BY date DESC, createdAt DESC")
    suspend fun entries(budget: String): List<Entry>
    @Query("SELECT * FROM entries WHERE id = :id")
    suspend fun entry(id: String): Entry?
    @Query("""SELECT * FROM entries WHERE budgetId = :budget AND accountId = :account AND currency = :currency
        AND accountCurrency = :accountCurrency AND type = :direction AND deletedAt IS NULL AND bankConversion IS NOT NULL
        AND date <= :day ORDER BY date DESC, id DESC""")
    suspend fun bankEntries(budget: String, account: String, currency: String, accountCurrency: String,
                            direction: dev.sharedledger.domain.EntryType, day: String): List<Entry>
    @Query("""SELECT budgetRate AS value, budgetRateDate AS date, budgetRateSource AS source FROM entries
        WHERE budgetId = :budgetId AND accountId = :accountId AND currency = :original AND budgetCurrency = :budget
        AND type = :direction AND deletedAt IS NULL AND date <= :day
        AND budgetRateConfirmedAt IS NOT NULL AND budgetRateSource = 'User-defined'
        AND budgetRate IS NOT NULL AND budgetRateDate IS NOT NULL AND (:except IS NULL OR id != :except)
        ORDER BY date DESC, budgetRateConfirmedAt DESC, id DESC LIMIT 1""")
    suspend fun latestBudgetRate(budgetId: String, accountId: String, original: String, budget: String,
                                 direction: dev.sharedledger.domain.EntryType, day: String, except: String?): RateQuote?
    @Query("SELECT * FROM rules WHERE budgetId = :budget AND deletedAt IS NULL ORDER BY start")
    fun rulesFlow(budget: String): Flow<List<Rule>>
    @Query("SELECT * FROM rules WHERE budgetId = :budget")
    suspend fun rules(budget: String): List<Rule>
    @Query("SELECT * FROM rules WHERE id = :id")
    suspend fun rule(id: String): Rule?
    @Query("SELECT * FROM rules WHERE active AND deletedAt IS NULL")
    suspend fun activeRules(): List<Rule>
    @Query("""SELECT * FROM rates WHERE base = :base AND target = :target AND
        (date = :day OR (date, source) IN (
            SELECT rateDate, source FROM rate_checks WHERE base = :base AND target = :target AND requestedDate = :day
        )) ORDER BY (source = 'Manual') DESC, date DESC, (source = 'Frankfurter') DESC, fetchedAt DESC LIMIT 1""")
    suspend fun rate(base: String, target: String, day: String): Rate?
    @Query("""SELECT * FROM rates WHERE base = :base AND target = :target AND date BETWEEN :start AND :end
        ORDER BY date DESC, (source = 'Frankfurter') DESC, fetchedAt DESC""")
    suspend fun rateWindow(base: String, target: String, start: String, end: String): List<Rate>
    @Query("""SELECT * FROM rates WHERE date BETWEEN :start AND :end AND
        ((base = :base AND target IN (:targets)) OR (target = :base AND base IN (:targets)))""")
    fun observeRateWindow(base: String, targets: List<String>, start: String, end: String): Flow<List<Rate>>
    @Query("""SELECT r.* FROM rates r
        WHERE ((r.base = :target AND r.target IN (:sources)) OR (r.target = :target AND r.base IN (:sources)))
        AND r.source != 'Manual' AND CAST(r.value AS REAL) > 0
        AND r.date = (SELECT max(q.date) FROM rates q
            WHERE q.base = r.base AND q.target = r.target AND q.date <= :day
            AND q.source != 'Manual' AND CAST(q.value AS REAL) > 0)
        ORDER BY r.date DESC, (r.target = :target) DESC, (r.source = 'Frankfurter') DESC, r.fetchedAt DESC""")
    fun latestForecastRates(target: String, sources: List<String>, day: String): Flow<List<Rate>>
    @Query("""SELECT r.* FROM rates r
        WHERE (r.base IN (:currencies) OR r.target IN (:currencies))
        AND r.date <= :day AND r.source != 'Manual' AND CAST(r.value AS REAL) > 0
        AND r.date = (SELECT max(q.date) FROM rates q
            WHERE q.base = r.base AND q.target = r.target AND q.date <= :day
            AND q.source != 'Manual' AND CAST(q.value AS REAL) > 0)
        ORDER BY r.date DESC, (r.source = 'Frankfurter') DESC, r.fetchedAt DESC, r.base, r.target""")
    fun latestReferenceEdges(currencies: List<String>, day: String): Flow<List<Rate>>
    @Query("""SELECT r.* FROM rates r WHERE r.base = :base AND r.target IN (:targets) AND r.source != 'Manual'
        AND r.date = (SELECT max(q.date) FROM rates q
            WHERE q.base = r.base AND q.target = r.target AND q.date <= :day AND q.source != 'Manual')
        ORDER BY r.date DESC, (r.source = 'Frankfurter') DESC, r.fetchedAt DESC""")
    fun currentRates(base: String, targets: List<String>, day: String): Flow<List<Rate>>
    @Query("SELECT * FROM rates WHERE source = 'Manual' ORDER BY date DESC, fetchedAt DESC")
    fun manualRates(): Flow<List<Rate>>
    @Query("SELECT * FROM rate_checks WHERE base = :base AND target = :target AND requestedDate = :day")
    suspend fun rateCheck(base: String, target: String, day: String): RateCheck?
    @Query("DELETE FROM rate_checks")
    suspend fun clearRateChecks()
    @Query("DELETE FROM rate_sync")
    suspend fun clearRateSync()
    @Query("SELECT * FROM rate_sync WHERE `key` = 0")
    suspend fun rateSync(): RateSyncRecord?
    @Query("SELECT * FROM rate_sync WHERE `key` = 0")
    fun rateSyncFlow(): Flow<RateSyncRecord?>
    @Query("""SELECT b.currency FROM budgets b WHERE b.deletedAt IS NULL AND (b.principal IS NULL OR b.principal = :principal)
        UNION SELECT a.currency FROM accounts a JOIN budgets b ON a.budgetId = b.id
        WHERE a.deletedAt IS NULL AND NOT a.archived AND b.deletedAt IS NULL AND (b.principal IS NULL OR b.principal = :principal)""")
    fun trackedCurrencies(principal: String?): Flow<List<String>>
    @Query("""SELECT e.* FROM entries e JOIN budgets b ON e.budgetId = b.id WHERE
        b.deletedAt IS NULL AND (b.principal IS NULL OR b.principal = :principal) AND b.role != 'VIEWER' AND
        e.deletedAt IS NULL AND e.type != 'TRANSFER' AND (e.accountAmount IS NULL OR e.budgetAmount IS NULL)
        AND NOT EXISTS (SELECT 1 FROM outbox o WHERE o.kind = 'entry' AND o.recordId = e.id AND o.remoteVersion IS NOT NULL)
        ORDER BY e.date, e.id""")
    fun unconvertedEntries(principal: String?): Flow<List<Entry>>
    @Query("SELECT * FROM settings WHERE `key` = 0")
    fun preferencesFlow(): Flow<Preferences?>
    @Query("SELECT * FROM settings WHERE `key` = 0")
    suspend fun preferences(): Preferences?
    @Query("SELECT * FROM members WHERE budgetId = :budget ORDER BY active DESC, name")
    fun members(budget: String): Flow<List<Member>>
    @Query("SELECT * FROM members WHERE budgetId = :budget ORDER BY active DESC, name")
    suspend fun membersOnce(budget: String): List<Member>
    @Query("SELECT * FROM members WHERE budgetId = :budget AND userId = :user AND active")
    suspend fun member(budget: String, user: String): Member?
    @Query("SELECT * FROM outbox ORDER BY budgetId, CASE kind WHEN 'budget' THEN 0 WHEN 'account' THEN 1 WHEN 'category' THEN 2 WHEN 'rule' THEN 3 WHEN 'adjustment' THEN 5 ELSE 4 END, CASE WHEN kind = 'adjustment' THEN rowid ELSE 0 END, recordId")
    suspend fun pending(): List<PendingChange>
    @Query("SELECT * FROM outbox")
    fun pendingFlow(): Flow<List<PendingChange>>
    @Query("SELECT * FROM outbox WHERE budgetId = :budget AND imported")
    fun pendingImports(budget: String): Flow<List<PendingChange>>
    @Query("SELECT * FROM import_links WHERE budgetId = :budget AND sourceBudgetId = :source")
    suspend fun importLinks(budget: String, source: String): List<ImportLink>
    @Query("SELECT * FROM outbox WHERE kind = :kind AND recordId = :record")
    suspend fun pending(kind: String, record: String): PendingChange?
    @Query("SELECT version FROM remote_versions WHERE kind = :kind AND recordId = :record")
    suspend fun version(kind: String, record: String): Long?
    @Query("DELETE FROM outbox WHERE kind = :kind AND recordId = :record")
    suspend fun removePending(kind: String, record: String)
    @Query("DELETE FROM outbox WHERE budgetId = :budget")
    suspend fun removeBudgetChanges(budget: String)
    @Query("DELETE FROM outbox WHERE principal = :principal")
    suspend fun removePrincipalChanges(principal: String)
    @Query("SELECT syncedAt FROM sync_checkpoints WHERE principal = :principal")
    suspend fun lastSync(principal: String): Long?
    @Query("SELECT syncedAt FROM sync_checkpoints WHERE principal = :principal")
    fun lastSyncFlow(principal: String): Flow<Long?>
    @Upsert suspend fun put(value: SyncCheckpoint)
    @Query("DELETE FROM sync_checkpoints WHERE principal = :principal")
    suspend fun removeSyncCheckpoint(principal: String)
    @Query("DELETE FROM remote_versions WHERE budgetId = :budget")
    suspend fun removeVersions(budget: String)
    @Query("DELETE FROM members WHERE budgetId = :budget")
    suspend fun removeMembers(budget: String)
    @Query("DELETE FROM budgets WHERE id = :budget")
    suspend fun purge(budget: String)

    @Upsert suspend fun put(value: Budget)
    @Upsert suspend fun put(value: Account)
    @Upsert suspend fun put(value: Category)
    @Upsert suspend fun put(value: Entry)
    @Upsert suspend fun put(value: Rule)
    @Upsert suspend fun put(value: Rate)
    @Upsert suspend fun putRates(values: List<Rate>)
    @Upsert suspend fun put(value: RateCheck)
    @Upsert suspend fun put(value: RateSyncRecord)
    @Upsert suspend fun put(value: Member)
    @Upsert suspend fun put(value: Preferences)
    @Upsert suspend fun put(value: PendingChange)
    @Upsert suspend fun put(value: RemoteVersion)
    @Upsert suspend fun putImportLinks(values: List<ImportLink>)
}

@Database(
    entities = [Budget::class, Account::class, Category::class, Entry::class, Rule::class, Rate::class, Member::class,
        Preferences::class, PendingChange::class, RemoteVersion::class, RateCheck::class, RateSyncRecord::class, ImportLink::class,
        BankLearningReset::class, SyncCheckpoint::class, PlanningRecord::class, BalanceAdjustment::class, PrivateGoalReservations::class, TemplateUsage::class],
    version = 13,
    exportSchema = true
)
@TypeConverters(BankConversionConverter::class, CategoryNamesConverter::class)
abstract class LedgerDatabase : RoomDatabase() {
    abstract fun ledger(): LedgerDao

    companion object {
        val MIGRATION_12_13 = object : androidx.room.migration.Migration(12, 13) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE categories ADD COLUMN localizedDescriptions TEXT")
            }
        }
        val MIGRATION_11_12 = object : androidx.room.migration.Migration(11, 12) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE categories ADD COLUMN defaultCategoryKey TEXT")
                db.execSQL("ALTER TABLE categories ADD COLUMN originalLanguage TEXT")
                db.execSQL("ALTER TABLE categories ADD COLUMN localizedNames TEXT")
                val legacy = db.query("SELECT id, budgetId, name, type, icon, color, `order` FROM categories").use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) {
                            val type = EntryType.entries.find { it.name == cursor.getString(3) } ?: continue
                            add(Category(cursor.getString(0), cursor.getString(1), cursor.getString(2), type,
                                cursor.getString(4), cursor.getLong(5), cursor.getInt(6)))
                        }
                    }
                }
                legacy.groupBy(Category::budgetId).values.flatMap(::identifyLegacyDefaults).forEach { row ->
                    row.defaultCategoryKey?.let { db.execSQL("UPDATE categories SET defaultCategoryKey = ? WHERE id = ?", arrayOf(it, row.id)) }
                }
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_categories_budgetId_type_defaultCategoryKey ON categories (budgetId, type, defaultCategoryKey)")
            }
        }
        val MIGRATION_10_11 = object : androidx.room.migration.Migration(10, 11) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS template_usage (budgetId TEXT NOT NULL, principal TEXT NOT NULL, templateId TEXT NOT NULL, usedAt INTEGER NOT NULL, PRIMARY KEY (budgetId, principal, templateId), FOREIGN KEY (budgetId) REFERENCES budgets (id) ON UPDATE NO ACTION ON DELETE CASCADE)")
            }
        }
        val MIGRATION_9_10 = object : androidx.room.migration.Migration(9, 10) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS private_goal_reservations (budgetId TEXT NOT NULL, principal TEXT NOT NULL, amounts TEXT NOT NULL, PRIMARY KEY (budgetId), FOREIGN KEY (budgetId) REFERENCES budgets (id) ON UPDATE NO ACTION ON DELETE CASCADE)")
                db.execSQL("DELETE FROM remote_versions WHERE kind = 'snapshot'")
            }
        }
        val MIGRATION_8_9 = object : androidx.room.migration.Migration(8, 9) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS balance_adjustments (id TEXT NOT NULL, budgetId TEXT NOT NULL, accountId TEXT NOT NULL, currency TEXT NOT NULL, amount TEXT NOT NULL, balanceBefore TEXT NOT NULL, date TEXT NOT NULL, effectiveAt INTEGER NOT NULL, zone TEXT NOT NULL, note TEXT NOT NULL, creator TEXT, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, deletedAt INTEGER, PRIMARY KEY (id), FOREIGN KEY (budgetId) REFERENCES budgets (id) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY (accountId) REFERENCES accounts (id) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_balance_adjustments_budgetId_date ON balance_adjustments (budgetId, date)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_balance_adjustments_accountId ON balance_adjustments (accountId)")
                db.execSQL("DELETE FROM remote_versions WHERE kind = 'snapshot'")
            }
        }

        val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS planning_records (id TEXT NOT NULL, budgetId TEXT NOT NULL, kind TEXT NOT NULL, payload TEXT NOT NULL, creator TEXT, shared INTEGER NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, deletedAt INTEGER, PRIMARY KEY (id), FOREIGN KEY (budgetId) REFERENCES budgets (id) ON UPDATE NO ACTION ON DELETE CASCADE)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_planning_records_budgetId_kind ON planning_records (budgetId, kind)")
                db.execSQL("DELETE FROM remote_versions WHERE kind = 'snapshot'")
            }
        }
        val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE entries ADD COLUMN budgetRateConfirmedAt INTEGER")
            }
        }

        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE outbox ADD COLUMN principal TEXT")
                db.execSQL("ALTER TABLE outbox ADD COLUMN failure TEXT")
                db.execSQL("UPDATE outbox SET principal = (SELECT principal FROM budgets WHERE budgets.id = outbox.budgetId)")
                db.execSQL("CREATE TABLE IF NOT EXISTS sync_checkpoints (principal TEXT NOT NULL, syncedAt INTEGER NOT NULL, PRIMARY KEY (principal))")
                db.execSQL("DELETE FROM remote_versions WHERE kind = 'snapshot'")
            }
        }

        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE entries ADD COLUMN bankConversion TEXT")
                db.execSQL("ALTER TABLE settings ADD COLUMN smartBankRates INTEGER NOT NULL DEFAULT 1")
                db.execSQL("""CREATE TABLE IF NOT EXISTS bank_learning_resets (
                    accountId TEXT NOT NULL, currency TEXT NOT NULL, accountCurrency TEXT NOT NULL, direction TEXT NOT NULL,
                    resetAt INTEGER NOT NULL, PRIMARY KEY (accountId, currency, accountCurrency, direction),
                    FOREIGN KEY (accountId) REFERENCES accounts (id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
            }
        }

        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE outbox ADD COLUMN imported INTEGER NOT NULL DEFAULT 0")
                db.execSQL("""CREATE TABLE IF NOT EXISTS import_links (
                    budgetId TEXT NOT NULL, sourceBudgetId TEXT NOT NULL, kind TEXT NOT NULL, sourceId TEXT NOT NULL,
                    targetId TEXT NOT NULL, PRIMARY KEY (budgetId, sourceBudgetId, kind, sourceId),
                    FOREIGN KEY (budgetId) REFERENCES budgets (id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
            }
        }

        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS index_entries_budgetId_payer_date ON entries (budgetId, payer, date)")
            }
        }

        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE rates_new (base TEXT NOT NULL, target TEXT NOT NULL, requestedDate TEXT NOT NULL,
                    date TEXT NOT NULL, value TEXT NOT NULL, source TEXT NOT NULL, fetchedAt INTEGER NOT NULL,
                    PRIMARY KEY (base, target, date, source))""")
                db.execSQL("""INSERT OR REPLACE INTO rates_new SELECT base, target, requestedDate, date, value, source, fetchedAt
                    FROM rates ORDER BY fetchedAt, requestedDate""")
                db.execSQL("""CREATE TABLE rate_checks (base TEXT NOT NULL, target TEXT NOT NULL, requestedDate TEXT NOT NULL,
                    rateDate TEXT, source TEXT, checkedAt INTEGER NOT NULL, retryable INTEGER NOT NULL,
                    PRIMARY KEY (base, target, requestedDate))""")
                db.execSQL("""INSERT OR REPLACE INTO rate_checks (base, target, requestedDate, rateDate, source, checkedAt, retryable)
                    SELECT base, target, requestedDate, date, source, fetchedAt, 0 FROM rates
                    WHERE source != 'Manual' AND date <= requestedDate AND date >= DATE(requestedDate, '-7 days')
                    ORDER BY date, (source = 'Frankfurter'), fetchedAt""")
                db.execSQL("DROP TABLE rates")
                db.execSQL("ALTER TABLE rates_new RENAME TO rates")
                db.execSQL("""CREATE TABLE rate_sync (`key` INTEGER NOT NULL, lastSuccess INTEGER, successDate TEXT,
                    lastAttempt INTEGER, incomplete INTEGER NOT NULL, retryable INTEGER NOT NULL, PRIMARY KEY (`key`))""")
                db.execSQL("ALTER TABLE settings ADD COLUMN automaticRates INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE outbox ADD COLUMN rateOnly INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}

class CategoryNamesConverter {
    @androidx.room.TypeConverter
    fun encode(value: Map<String, String>?): String? =
        value?.let { ledgerJson.encodeToString(kotlinx.serialization.serializer<Map<String, String>>(), it) }

    @androidx.room.TypeConverter
    fun decode(value: String?): Map<String, String>? =
        value?.let { ledgerJson.decodeFromString(kotlinx.serialization.serializer<Map<String, String>>(), it) }
}
