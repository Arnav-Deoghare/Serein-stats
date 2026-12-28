package com.serein.stats.data

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

// How usage is stored:
//   visits      every stretch of time an app was on screen, to the millisecond. Never deleted.
//   day_totals  the same time added up per app and day, so long ranges stay fast. Can be rebuilt.
//   gaps        stretches that were lost because Android deleted its log before Serein read it.
//   daily_usage whole-minute days saved by older versions, for days that have no visits.
// Which apps count is decided when reading, so changing it also changes past days.

// ── Entities ──────────────────────────────────────────────────

@Entity(tableName = "apps", indices = [Index("packageName", unique = true)])
data class AppRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String,
    val label: String,
    /** Set when someone chose whether this app counts; null follows the default rule. */
    val counted: Boolean? = null
)

/** A visit never crosses midnight: one that does is stored as two. */
@Entity(
    tableName = "visits",
    primaryKeys = ["startedAt", "appId"],
    indices = [Index("appId", "startedAt")]
)
data class Visit(
    val appId: Long,
    val startedAt: Long,
    val endedAt: Long,
    /** Time on screen. A little less than the full span when the app switched between its own screens. */
    val millis: Long
)

@Entity(tableName = "day_totals", primaryKeys = ["day", "appId"], indices = [Index("appId", "day")])
data class DayTotal(
    val day: Long,             // days since 1970-01-01, local calendar
    val appId: Long,
    val millis: Long,
    val opens: Int
)

@Entity(tableName = "unlocks")
data class Unlock(@PrimaryKey val at: Long)

/** Where the next read of Android's event log starts, and when the last one was. */
@Entity(tableName = "sync_state")
data class SyncState(@PrimaryKey val id: Int = 1, val readFrom: Long, val readAt: Long? = null)

/** A stretch of time that Serein couldn't record. */
@Entity(tableName = "gaps")
data class Gap(@PrimaryKey val startedAt: Long, val endedAt: Long)

/** One row per app and day, in whole minutes, from versions that didn't record visits. */
@Entity(tableName = "daily_usage", primaryKeys = ["date", "packageName"])
data class DailyUsage(
    val date: String,          // yyyy-MM-dd, local device day
    val packageName: String,
    val appLabel: String,
    val durationMinutes: Long,
    val recordedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "app_limits")
data class AppLimit(
    @PrimaryKey val packageName: String,
    val appLabel: String,
    val dailyLimitMinutes: Int   // 0 = no limit
)

// ── DAO ────────────────────────────────────────────────────────

data class DaySum(val day: Long, val millis: Long)
data class MonthSum(val month: String, val appId: Long, val millis: Long)
data class MonthDays(val month: String, val days: Int)

@Dao
interface UsageDao {
    // Apps
    @Query("SELECT * FROM apps")
    suspend fun apps(): List<AppRecord>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addApp(app: AppRecord): Long

    @Query("UPDATE apps SET label = :label WHERE id = :id")
    suspend fun setLabel(id: Long, label: String)

    @Query("UPDATE apps SET counted = :counted WHERE id = :id")
    suspend fun setCounted(id: Long, counted: Boolean?)

    // Visits
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addVisits(visits: List<Visit>): List<Long>

    @Query("UPDATE visits SET endedAt = :endedAt, millis = :millis WHERE startedAt = :startedAt AND appId = :appId AND millis < :millis")
    suspend fun extendVisit(appId: Long, startedAt: Long, endedAt: Long, millis: Long)

    @Query("DELETE FROM visits WHERE startedAt >= :from")
    suspend fun deleteVisitsFrom(from: Long)

    @Query("SELECT * FROM visits WHERE startedAt >= :from AND startedAt < :to ORDER BY startedAt, appId")
    suspend fun visitsBetween(from: Long, to: Long): List<Visit>

    @Query("SELECT * FROM visits WHERE appId = :appId AND startedAt >= :from AND startedAt < :to ORDER BY startedAt")
    suspend fun appVisitsBetween(appId: Long, from: Long, to: Long): List<Visit>

    /** The next page after the visit ([startedAt], [appId]), so any number can be read a page at a time. */
    @Query("SELECT * FROM visits WHERE startedAt > :startedAt OR (startedAt = :startedAt AND appId > :appId) ORDER BY startedAt, appId LIMIT :limit")
    suspend fun visitsAfter(startedAt: Long, appId: Long, limit: Int): List<Visit>

    @Query("SELECT MIN(startedAt) FROM visits")
    suspend fun firstVisit(): Long?

    @Query("SELECT MAX(endedAt) FROM visits WHERE appId = :appId AND startedAt >= :from")
    suspend fun lastUse(appId: Long, from: Long): Long?

    @Query("SELECT MAX(startedAt) FROM visits")
    suspend fun lastVisit(): Long?

    // Totals
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putTotals(totals: List<DayTotal>)

    @Query("DELETE FROM day_totals WHERE day BETWEEN :first AND :last")
    suspend fun deleteTotals(first: Long, last: Long)

    @Query("SELECT day, SUM(millis) AS millis FROM day_totals WHERE appId NOT IN (:hidden) GROUP BY day ORDER BY day")
    suspend fun dayTotals(hidden: List<Long>): List<DaySum>

    @Query("SELECT * FROM day_totals WHERE day = :day AND appId NOT IN (:hidden) AND millis > 0 ORDER BY millis DESC")
    suspend fun totalsOn(day: Long, hidden: List<Long>): List<DayTotal>

    @Query("SELECT day, millis FROM day_totals WHERE appId = :appId AND day >= :first ORDER BY day")
    suspend fun appTotalsFrom(appId: Long, first: Long): List<DaySum>

    @Query("SELECT strftime('%Y-%m', day * 86400, 'unixepoch') AS month, appId, SUM(millis) AS millis FROM day_totals WHERE appId NOT IN (:hidden) GROUP BY month, appId")
    suspend fun monthTotals(hidden: List<Long>): List<MonthSum>

    @Query("SELECT strftime('%Y-%m', day * 86400, 'unixepoch') AS month, COUNT(DISTINCT day) AS days FROM day_totals WHERE appId NOT IN (:hidden) AND millis > 0 GROUP BY month")
    suspend fun monthDays(hidden: List<Long>): List<MonthDays>

    // Unlocks
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addUnlocks(unlocks: List<Unlock>)

    @Query("DELETE FROM unlocks WHERE at >= :from")
    suspend fun deleteUnlocksFrom(from: Long)

    @Query("SELECT COUNT(*) FROM unlocks WHERE at >= :from AND at < :to")
    suspend fun countUnlocks(from: Long, to: Long): Int

    @Query("SELECT at FROM unlocks WHERE at > :after ORDER BY at LIMIT :limit")
    suspend fun unlocksAfter(after: Long, limit: Int): List<Long>

    // Sync
    @Query("SELECT * FROM sync_state WHERE id = 1")
    suspend fun syncState(): SyncState?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setSyncState(state: SyncState)

    // Gaps
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addGaps(gaps: List<Gap>)

    @Query("SELECT * FROM gaps ORDER BY startedAt")
    suspend fun gaps(): List<Gap>

    /** Whether anything is saved for a stretch of time, such as after restoring a backup. */
    @Query("SELECT EXISTS(SELECT 1 FROM visits WHERE startedAt >= :from AND startedAt < :to)")
    suspend fun hasVisits(from: Long, to: Long): Boolean

    // Timers
    @Query("SELECT * FROM app_limits WHERE dailyLimitMinutes > 0")
    suspend fun limits(): List<AppLimit>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setLimit(limit: AppLimit)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addLimit(limit: AppLimit)

    @Query("DELETE FROM app_limits WHERE packageName = :packageName")
    suspend fun deleteLimit(packageName: String)

    // Days from older versions
    @Query("SELECT * FROM daily_usage WHERE date BETWEEN :first AND :last")
    suspend fun oldDays(first: String, last: String): List<DailyUsage>

    @Query("DELETE FROM daily_usage WHERE date = :date")
    suspend fun deleteOldDay(date: String)

    @Query("SELECT MIN(date) FROM daily_usage")
    suspend fun firstOldDay(): String?

    @Query("SELECT MAX(date) FROM daily_usage")
    suspend fun lastOldDay(): String?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addOldDays(days: List<DailyUsage>): List<Long>

    @Query("UPDATE daily_usage SET durationMinutes = :minutes WHERE date = :date AND packageName = :packageName AND durationMinutes < :minutes")
    suspend fun raiseOldDay(date: String, packageName: String, minutes: Long)
}

// ── Database ───────────────────────────────────────────────────

@Database(
    entities = [AppRecord::class, Visit::class, DayTotal::class, Unlock::class, SyncState::class,
        Gap::class, DailyUsage::class, AppLimit::class],
    version = 4,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun usageDao(): UsageDao

    companion object {
        private const val CREATE_DAILY_USAGE = """
            CREATE TABLE IF NOT EXISTS daily_usage (
                date TEXT NOT NULL,
                packageName TEXT NOT NULL,
                appLabel TEXT NOT NULL,
                durationMinutes INTEGER NOT NULL,
                recordedAt INTEGER NOT NULL,
                PRIMARY KEY(date, packageName)
            )"""

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) = db.execSQL(CREATE_DAILY_USAGE)
        }

        /** Adds the visit log, and carries every saved day over into the new totals. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS apps (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, packageName TEXT NOT NULL, label TEXT NOT NULL, counted INTEGER)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_apps_packageName ON apps (packageName)")
                db.execSQL("CREATE TABLE IF NOT EXISTS visits (appId INTEGER NOT NULL, startedAt INTEGER NOT NULL, endedAt INTEGER NOT NULL, millis INTEGER NOT NULL, PRIMARY KEY(startedAt, appId))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_visits_appId_startedAt ON visits (appId, startedAt)")
                db.execSQL("CREATE TABLE IF NOT EXISTS day_totals (day INTEGER NOT NULL, appId INTEGER NOT NULL, millis INTEGER NOT NULL, opens INTEGER NOT NULL, PRIMARY KEY(day, appId))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_day_totals_appId_day ON day_totals (appId, day)")
                db.execSQL("CREATE TABLE IF NOT EXISTS unlocks (at INTEGER NOT NULL, PRIMARY KEY(at))")
                db.execSQL("CREATE TABLE IF NOT EXISTS sync_state (id INTEGER NOT NULL, readFrom INTEGER NOT NULL, PRIMARY KEY(id))")

                // usage_sessions was only ever a per-day record too, under another name.
                db.execSQL("""
                    INSERT OR IGNORE INTO daily_usage (date, packageName, appLabel, durationMinutes, recordedAt)
                    SELECT date, packageName, MAX(appLabel), SUM(durationMinutes), MAX(recordedAt)
                    FROM usage_sessions GROUP BY date, packageName""")
                db.execSQL("DROP TABLE usage_sessions")

                db.execSQL("INSERT OR IGNORE INTO apps (packageName, label) SELECT packageName, MAX(appLabel) FROM daily_usage GROUP BY packageName")
                db.execSQL("""
                    INSERT INTO day_totals (day, appId, millis, opens)
                    SELECT CAST(strftime('%s', d.date) AS INTEGER) / 86400, a.id, d.durationMinutes * 60000, 0
                    FROM daily_usage d JOIN apps a ON a.packageName = d.packageName
                    WHERE strftime('%s', d.date) IS NOT NULL""")
            }
        }

        /** Remembers when Serein last read Android's log, and what was lost in between. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS gaps (startedAt INTEGER NOT NULL, endedAt INTEGER NOT NULL, PRIMARY KEY(startedAt))")
                db.execSQL("ALTER TABLE sync_state ADD COLUMN readAt INTEGER")
                // The end of the last visit is the best guess for the time before this was kept.
                db.execSQL("UPDATE sync_state SET readAt = (SELECT MAX(endedAt) FROM visits)")
            }
        }

        @Volatile private var INSTANCE: AppDatabase? = null

        fun get(context: android.content.Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "serein.db")
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build().also { INSTANCE = it }
            }

        /** For tests, which each start with their own database. */
        @androidx.annotation.VisibleForTesting
        fun close() = synchronized(this) {
            INSTANCE?.close()
            INSTANCE = null
        }
    }
}
