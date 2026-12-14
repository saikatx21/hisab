package com.example.pos.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Local storage. Two tables:
 *
 *  - [ProductEntity]: a cache of the server catalog so the terminal opens
 *    and sells with no network at all.
 *  - [SaleEntity]: the offline queue. Every sale lands here first, always,
 *    even when online. The sync worker is the only thing that talks to the
 *    server, so there is exactly one code path to get wrong.
 */

@Entity(tableName = "products")
data class ProductEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** Money in integer paise, matching the API. Doubles lose fractions once
     *  you sum them, and a POS sums every line of every sale. */
    val pricePaise: Int,
    /** Integer milli-units from the server. Null for a service: no stock is
     *  different from none left. A zero here means no whole or partial stock. */
    @ColumnInfo(name = "stock") val stockMilli: Long?,
    /** "good" or "service". Drives whether stock is checked at all. */
    val kind: String = "good",
    /** HSN for a good, SAC for a service. Copied onto the bill. */
    val taxCode: String = "",
    /** GST rate in basis points (1800 = 18%). Integers, so a rate can never
     *  arrive as 0.17999999999999999. */
    val gstRateBps: Int = 0,
    /** Unit Quantity Code. "NA" for services. */
    val unit: String = "PCS",
    /** Null means follow the shop-wide setting. */
    val priceMode: String? = null,
    /** Short number typed at the counter. */
    val code: String? = null,
    /** What a scanner emits. */
    val barcode: String? = null,
    @ColumnInfo(defaultValue = "'general'") val category: String = "general",
    /** R2 object key for the tile image; null renders a coloured initial. */
    val imageKey: String? = null,
    /** Server-supplied purchase price in paise; nullable for services/legacy items. */
    @ColumnInfo(name = "purchase_price_paise") val purchasePricePaise: Long? = null,
)

@Entity(tableName = "sales")
data class SaleEntity(
    /** Device-generated UUID. Sent to the server as `client_ref`, where a
     *  unique index turns a retried upload into a no-op instead of a
     *  duplicate sale. This is the whole offline-safety story. */
    @PrimaryKey val clientRef: String,
    /** Money in integer paise, matching the API. */
    val totalPaise: Int,
    /** Line items as a JSON array string: [{"id","name","price","qty"}].
     *  Stored pre-serialized so the worker can forward it untouched. */
    val itemsJson: String,
    val soldAtMillis: Long,
    val synced: Boolean = false,
    /**
     * Set when the server rejected this sale in a way retrying can't fix
     * (4xx). The row leaves the retry loop but is NOT marked synced — marking
     * it synced would disguise a lost sale as a successful one, so real money
     * would vanish with nothing to show it. Surfaced in the UI instead.
     */
    val failed: Boolean = false,
    /**
     * cash | upi | card | bank | credit | cheque. Decides which account the sale settles
     * against server-side — credit posts to Sundry Debtors rather than Cash.
     *
     * @ColumnInfo(defaultValue) is required, not decorative: a Kotlin default is
     * not a SQL DEFAULT, and SQLite cannot ADD COLUMN ... NOT NULL without one.
     * Room compares column defaults when it validates the schema after a
     * migration, so without this annotation the entity and MIGRATION_1_2 would
     * disagree and the app would crash on upgrade.
     */
    @ColumnInfo(defaultValue = "cash") val paymentMode: String = "cash",
    /** JSON payment allocations; cheque allocations are Android Keystore encrypted at rest in the offline queue. */
    val paymentsJson: String? = null,
    /** Customer party attribution for a credit sale; captured before offline queueing. */
    val partyId: Int? = null,
    /** Optional invoice-only metadata; carried in the queue so offline retries preserve it. */
    @ColumnInfo(defaultValue = "'{}'") val documentDetailsJson: String = "{}",
)

/**
 * Tenant-scoped customer lookup cache. It contains only the fields the till is
 * allowed to see; private party details and balances never enter the device
 * cache. The server-provided company scope is part of the primary key so a
 * later login cannot read another entity's customer IDs.
 */
@Entity(
    tableName = "customers",
    primaryKeys = ["scope", "id"],
    indices = [Index(value = ["scope"])],
)
data class CustomerEntity(
    val scope: String,
    val id: Int,
    val code: String,
    val name: String,
)

/** Full, company-scoped party list cache for the Parties and Home screens. */
@Entity(
    tableName = "company_parties",
    primaryKeys = ["scope", "id"],
)
data class CachedPartyEntity(
    val scope: String,
    val id: Int,
    val code: String,
    val name: String,
    @ColumnInfo(name = "party_type") val partyType: String,
    val gstin: String?,
    val phone: String?,
    @ColumnInfo(name = "group_id") val groupId: Int?,
    @ColumnInfo(name = "last_transaction_date") val lastTransactionDate: String?,
    @ColumnInfo(name = "latitude_e7") val latitudeE7: Long? = null,
    @ColumnInfo(name = "longitude_e7") val longitudeE7: Long? = null,
    @ColumnInfo(name = "radius_m") val radiusM: Int? = null,
    @ColumnInfo(name = "capture_accuracy_m") val captureAccuracyM: Int? = null,
)

/** Company-scoped, read-only response snapshot for dashboard and report screens. */
@Entity(tableName = "report_snapshots", primaryKeys = ["scope", "cache_key"])
data class ReportSnapshotEntity(
    val scope: String,
    @ColumnInfo(name = "cache_key") val cacheKey: String,
    val payload: String,
    @ColumnInfo(name = "cached_at_millis") val cachedAtMillis: Long,
)

@Dao
interface PosDao {

    // --- catalog -----------------------------------------------------------
    @Query("SELECT * FROM products ORDER BY name")
    suspend fun products(): List<ProductEntity>

    // --- customer lookup cache ---------------------------------------------
    @Query("SELECT * FROM customers WHERE scope = :scope ORDER BY name, id")
    suspend fun customers(scope: String): List<CustomerEntity>

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertCustomers(customers: List<CustomerEntity>)

    @Query("DELETE FROM customers WHERE scope = :scope")
    suspend fun clearCustomers(scope: String)

    @Query("SELECT * FROM company_parties WHERE scope = :scope ORDER BY name, id")
    suspend fun companyParties(scope: String): List<CachedPartyEntity>

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertCompanyParties(parties: List<CachedPartyEntity>)

    @Query("DELETE FROM company_parties WHERE scope = :scope")
    suspend fun clearCompanyParties(scope: String)

    @Query("SELECT * FROM report_snapshots WHERE scope = :scope AND cache_key = :cacheKey LIMIT 1")
    suspend fun reportSnapshot(scope: String, cacheKey: String): ReportSnapshotEntity?

    @Query("SELECT * FROM report_snapshots WHERE scope = :scope AND cache_key LIKE '/reports/%' ORDER BY cached_at_millis DESC LIMIT 12")
    suspend fun recentReportSnapshots(scope: String): List<ReportSnapshotEntity>

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertReportSnapshot(snapshot: ReportSnapshotEntity)

    @Query("DELETE FROM report_snapshots WHERE scope = :scope AND cache_key NOT IN (SELECT cache_key FROM report_snapshots WHERE scope = :scope ORDER BY cached_at_millis DESC LIMIT 40)")
    suspend fun trimReportSnapshots(scope: String)

    @Query("DELETE FROM report_snapshots WHERE scope = :scope")
    suspend fun clearReportSnapshots(scope: String)

    @androidx.room.Transaction
    suspend fun replaceCompanyParties(
        scope: String,
        parties: List<CachedPartyEntity>,
        preserveGeofencePins: Boolean = true,
    ) {
        val rows = if (preserveGeofencePins) {
            val existing = companyParties(scope).associateBy(CachedPartyEntity::id)
            parties.map { party ->
                val old = existing[party.id]
                party.copy(
                    latitudeE7 = party.latitudeE7 ?: old?.latitudeE7,
                    longitudeE7 = party.longitudeE7 ?: old?.longitudeE7,
                    radiusM = party.radiusM ?: old?.radiusM,
                    captureAccuracyM = party.captureAccuracyM ?: old?.captureAccuracyM,
                )
            }
        } else parties
        clearCompanyParties(scope)
        upsertCompanyParties(rows)
    }

    /** Replace one entity's minimal customer projection atomically. */
    @androidx.room.Transaction
    suspend fun replaceCustomerCache(scope: String, customers: List<CustomerEntity>) {
        clearCustomers(scope)
        upsertCustomers(customers)
    }

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertProducts(products: List<ProductEntity>)

    @Query("UPDATE products SET imageKey = :imageKey WHERE id = :id")
    suspend fun setProductImageKey(id: String, imageKey: String)

    @Query("DELETE FROM products")
    suspend fun clearProducts()

    /**
     * Replace the whole cached catalog in one transaction.
     *
     * An upsert alone would never remove anything, so an item deactivated on the
     * server would stay sellable on this device forever — the tile would keep
     * working offline and every sale of it would be rejected at sync. Replacing
     * wholesale is also simpler than diffing, and the catalog is small.
     *
     * @Transaction matters: without it a crash between the delete and the insert
     * would leave the till with an empty catalog and no way to sell anything
     * until the network came back.
     */
    @androidx.room.Transaction
    suspend fun replaceCatalog(products: List<ProductEntity>) {
        clearProducts()
        upsertProducts(products)
    }

    /** A server snapshot must not overwrite stock decrements for queued offline sales. */
    @androidx.room.Transaction
    suspend fun replaceCatalogWhenSalesQueueIsClear(products: List<ProductEntity>): Boolean {
        if (pendingCount() > 0) return false
        replaceCatalog(products)
        return true
    }

    /**
     * Local stock decrement so an offline device stops selling air.
     *
     * `stock IS NOT NULL` leaves services alone: their stock is null by design,
     * and MAX(0, NULL - n) would write a 0, which every stock check reads as
     * "out of stock" — a service would become unsellable after being sold once.
     */
    @Query("UPDATE products SET stock = MAX(0, stock - :qtyMilli) WHERE id = :id AND stock IS NOT NULL")
    suspend fun decrementStock(id: String, qtyMilli: Long)

    // No per-term lookup queries here on purpose. A catalog is hundreds of rows,
    // the till already holds all of them in memory to draw the tiles, and
    // `findItem` in ui/Totals.kt searches that list — synchronously, with no
    // coroutine hop between a keystroke and a result, and unit-tested without a
    // database. A DAO round trip per keypress would be slower and harder to test.

    // --- offline queue -----------------------------------------------------
    @Insert
    suspend fun queueSale(sale: SaleEntity)

    /** Sales still worth sending. Excludes ones the server permanently refused. */
    @Query("SELECT * FROM sales WHERE synced = 0 AND failed = 0 ORDER BY soldAtMillis")
    suspend fun pendingSales(): List<SaleEntity>

    @Query("SELECT COUNT(*) FROM sales WHERE synced = 0 AND failed = 0")
    suspend fun pendingCount(): Int

    /** Sales the server refused. These need a human to look at them. */
    @Query("SELECT COUNT(*) FROM sales WHERE failed = 1")
    suspend fun failedCount(): Int

    @Query("SELECT * FROM sales WHERE failed = 1 ORDER BY soldAtMillis")
    suspend fun failedSales(): List<SaleEntity>

    @Query("UPDATE sales SET synced = 1 WHERE clientRef = :ref")
    suspend fun markSynced(ref: String)

    @Query("UPDATE sales SET failed = 1 WHERE clientRef = :ref")
    suspend fun markFailed(ref: String)

    /** Put failed sales back in the queue, e.g. after fixing a bad token. */
    @Query("UPDATE sales SET failed = 0 WHERE failed = 1")
    suspend fun retryFailed()
}

/**
 * Schema version 2: `products` gained GST, entry-code and image columns, and
 * `priceCents` became `pricePaise`.
 *
 * A real migration is written even though no APK has shipped yet. The cost is
 * twenty lines; the cost of getting it wrong is a crash loop on a till that
 * holds unsynced sales, and by then the only fix in the field would be
 * uninstalling — which destroys the record of money already taken.
 *
 * NEVER use fallbackToDestructiveMigration() here. It drops tables, and `sales`
 * is the only place an offline sale exists until it reaches the server.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // `products` is only a cache of the server catalog, so it can be rebuilt
        // from scratch — the next successful fetch refills it, and until then the
        // till shows an empty catalog rather than wrong prices. Recreating is
        // safer than a column-by-column rename on a table whose old rows carry a
        // now-ambiguous money unit.
        db.execSQL("DROP TABLE IF EXISTS products")
        // NO SQL DEFAULT clauses here, deliberately.
        //
        // A Kotlin default (`val kind: String = "good"`) is not a SQL DEFAULT, and
        // Room compares column defaults when it validates the schema after a
        // migration. A DEFAULT here that no @ColumnInfo(defaultValue) declares
        // would fail that check and crash the app on upgrade. They would also
        // never be used: Room always supplies every column on insert.
        db.execSQL(
            """CREATE TABLE products (
                 id TEXT NOT NULL PRIMARY KEY,
                 name TEXT NOT NULL,
                 pricePaise INTEGER NOT NULL,
                 stock INTEGER,
                 kind TEXT NOT NULL,
                 taxCode TEXT NOT NULL,
                 gstRateBps INTEGER NOT NULL,
                 unit TEXT NOT NULL,
                 priceMode TEXT,
                 code TEXT,
                 barcode TEXT,
                 imageKey TEXT
               )"""
        )
        // `sales` is migrated by copying, never dropped outright: every unsynced
        // row in it is money that exists nowhere else yet.
        //
        // Copy-and-rename rather than ALTER TABLE ... RENAME COLUMN, which needs
        // SQLite 3.25+ (Android 11 / API 30) while minSdk here is 24. Branching on
        // the version would mean one path that runs on modern phones and one that
        // only runs on old ones and so never gets exercised — on the code that
        // moves unsynced sales. One path that works everywhere is worth more than
        // the three statements it costs.
        //
        // "cents" and "paise" were both already 1/100 of the currency unit, so
        // this renames a column; it does not convert any value.
        //
        // Only `paymentMode` carries a SQL DEFAULT, because only it declares
        // @ColumnInfo(defaultValue). Room compares defaults when validating the
        // schema after a migration, so a DEFAULT here that the entity does not
        // declare would crash the app on upgrade.
        db.execSQL(
            """CREATE TABLE sales_new (
                 clientRef TEXT NOT NULL PRIMARY KEY,
                 totalPaise INTEGER NOT NULL,
                 itemsJson TEXT NOT NULL,
                 soldAtMillis INTEGER NOT NULL,
                 synced INTEGER NOT NULL,
                 failed INTEGER NOT NULL,
                 paymentMode TEXT NOT NULL DEFAULT 'cash'
               )"""
        )
        db.execSQL(
            """INSERT INTO sales_new
                 (clientRef, totalPaise, itemsJson, soldAtMillis, synced, failed, paymentMode)
               SELECT clientRef, totalCents, itemsJson, soldAtMillis, synced, failed, 'cash'
                 FROM sales"""
        )
        db.execSQL("DROP TABLE sales")
        db.execSQL("ALTER TABLE sales_new RENAME TO sales")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE sales ADD COLUMN paymentsJson TEXT")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Nullable so every existing cash/UPI/card/credit queue row remains valid.
        // The selected customer is immutable once a sale is queued and is sent
        // from this row during retry, never reconstructed from Activity state.
        db.execSQL("ALTER TABLE sales ADD COLUMN partyId INTEGER")
    }
}

/** Schema version 5 adds the tenant-scoped, minimal customer lookup cache. */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE customers (
                 scope TEXT NOT NULL,
                 id INTEGER NOT NULL,
                 code TEXT NOT NULL,
                 name TEXT NOT NULL,
                 PRIMARY KEY (scope, id)
               )"""
        )
        db.execSQL("CREATE INDEX index_customers_scope ON customers (scope)")
    }
}

/** Schema version 6 stores the server's three-decimal stock quantity in milli-units. */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Products are a replaceable cache. Convert whole quantities to milli-units;
        // NULL remains NULL for non-stock services and unknown quantities.
        db.execSQL("UPDATE products SET stock = stock * 1000 WHERE stock IS NOT NULL")
        db.execSQL("ALTER TABLE products ADD COLUMN category TEXT NOT NULL DEFAULT 'general'")
    }
}

/** Schema version 7 caches the server's purchase price for offline item cards. */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // The catalogue is a cache; old rows keep a null price until refreshed.
        db.execSQL("ALTER TABLE products ADD COLUMN purchase_price_paise INTEGER")
    }
}

/** Schema version 8 adds a tenant-scoped party-list cache; it contains no balances. */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE company_parties (
                 scope TEXT NOT NULL,
                 id INTEGER NOT NULL,
                 code TEXT NOT NULL,
                 name TEXT NOT NULL,
                 party_type TEXT NOT NULL,
                 gstin TEXT,
                 phone TEXT,
                 group_id INTEGER,
                 last_transaction_date TEXT,
                 PRIMARY KEY (scope, id)
               )"""
        )
    }
}

/** Schema version 9 adds a bounded company-scoped cache for read-only reports. */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE report_snapshots (
                 scope TEXT NOT NULL,
                 cache_key TEXT NOT NULL,
                 payload TEXT NOT NULL,
                 cached_at_millis INTEGER NOT NULL,
                 PRIMARY KEY (scope, cache_key)
               )"""
        )
    }
}

/** Schema version 10 retains optional invoice metadata on queued offline sales. */
val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE sales ADD COLUMN documentDetailsJson TEXT NOT NULL DEFAULT '{}' ")
    }
}

/** Schema version 11 caches company-scoped party geofences for offline sale lookup. */
val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE company_parties ADD COLUMN latitude_e7 INTEGER")
        db.execSQL("ALTER TABLE company_parties ADD COLUMN longitude_e7 INTEGER")
        db.execSQL("ALTER TABLE company_parties ADD COLUMN radius_m INTEGER")
        db.execSQL("ALTER TABLE company_parties ADD COLUMN capture_accuracy_m INTEGER")
    }
}

@Database(entities = [ProductEntity::class, CustomerEntity::class, CachedPartyEntity::class, ReportSnapshotEntity::class, SaleEntity::class], version = 11)
abstract class PosDb : RoomDatabase() {
    abstract fun dao(): PosDao

    companion object {
        @Volatile private var instance: PosDb? = null

        private const val CATALOG_SCOPE_PREFS = "hisab.catalog_scope"
        private const val CATALOG_SCOPE_KEY = "company_id"

        /** Single shared instance; Room is thread-safe once built. */
        fun get(context: Context): PosDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext, PosDb::class.java, "pos.db"
            ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11)
                .build().also { instance = it }
        }

        /**
         * Products are a replaceable cache, unlike the offline sales queue.
         * Clear only that cache when the server session changes company so a new
         * tenant never sees another tenant's catalogue on the device.
         */
        suspend fun switchCatalogScope(context: Context, companyId: String?) {
            val app = context.applicationContext
            val prefs = app.getSharedPreferences(CATALOG_SCOPE_PREFS, Context.MODE_PRIVATE)
            val previous = prefs.getString(CATALOG_SCOPE_KEY, null)
            val current = CatalogScopePolicy.normalize(companyId)
            if (!CatalogScopePolicy.shouldClear(previous, current)) return

            get(app).dao().clearProducts()
            prefs.edit().apply {
                if (current == null) remove(CATALOG_SCOPE_KEY)
                else putString(CATALOG_SCOPE_KEY, current)
            }.apply()
        }

        /** Remove tenant-private lookup and report snapshots on sign-out or company purge. */
        suspend fun clearCompanyCache(context: Context, companyId: String) {
            get(context.applicationContext).dao().apply {
                clearCustomers(companyId)
                clearCompanyParties(companyId)
                clearReportSnapshots(companyId)
            }
        }
    }
}
