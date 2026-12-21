package com.example.pos.data

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class LocalRoomRuntimeTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun installVersion17(name: String, upgraded: Boolean) {
        val callback = object : SupportSQLiteOpenHelper.Callback(17) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                val version = if (upgraded) 9 else 17
                val relativeSchema = "schemas/com.example.pos.data.PosDb/$version.json"
                val schema = listOf(File("app/$relativeSchema"), File(relativeSchema))
                    .firstOrNull(File::isFile) ?: error("Room schema not found: $relativeSchema")
                val tables = JSONObject(schema.readText()).getJSONObject("database").getJSONArray("entities")
                repeat(tables.length()) { index ->
                    val table = tables.getJSONObject(index)
                    fun execute(definition: JSONObject) {
                        val sql = definition.getString("createSql")
                        db.execSQL(sql.replace("\${TABLE_NAME}", table.getString("tableName")))
                    }
                    execute(table)
                    table.optJSONArray("indices")?.let { indices ->
                        repeat(indices.length()) { execute(indices.getJSONObject(it)) }
                    }
                }
                if (upgraded) {
                    listOf(MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13,
                        MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17)
                        .forEach { it.migrate(db) }
                }
                db.execSQL("""INSERT INTO local_sale_documents VALUES
                    ('a','ref','2026-12-15','INV-1',100,'cash',NULL,'{}','{}',500)""")
                db.execSQL("""INSERT INTO local_sale_verification_outbox VALUES
                    ('a','ref','2026-12-15',500,'pending',3,700,NULL,NULL)""")
            }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = error("fixture")
        }
        val config = SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(callback).build()
        FrameworkSQLiteOpenHelperFactory().create(config).use { assertEquals(17, it.writableDatabase.version) }
    }

    @Test fun roomMigratesBothKindsOfVersion17WithoutLosingAPendingInvoice() = runBlocking {
        for (upgraded in listOf(true, false)) {
            val name = "v17-$upgraded.db"
            installVersion17(name, upgraded)
            val db = PosDb.open(context, name)
            try {
                val dao = db.dao()
                val sale = requireNotNull(dao.localSaleDocument("a", "ref"))
                assertEquals("INV-1", sale.documentNumber)
                assertEquals(100L, sale.totalPaise)
                assertNull(sale.deviceSequence)
                assertNull(dao.localSaleDocument("b", "ref"))
                assertTrue(dao.localSaleVerificationDay("a", "2026-12-15", 1000L).isEmpty())
                db.openHelper.readableDatabase.query(
                    "SELECT status, last_error_code, attempt_count FROM local_sale_verification_outbox WHERE scope='a'"
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(if (upgraded) "mismatch" else "unsequenced_legacy", cursor.getString(0))
                    assertEquals("unsequenced_legacy", cursor.getString(1))
                    assertEquals(3, cursor.getInt(2))
                }
            } finally {
                db.close()
            }
        }
    }

    @Test fun freshCompanyEnforcesBalancedImmutableBooksInSQLite() {
        val db = PosDb.get(context).openHelper.writableDatabase
        assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
            db.execSQL("""INSERT INTO local_ledger_vouchers
                (scope, client_ref, type, reference, narration, voucher_date, total_paise, line_count, posted_at_millis, actor_user_id)
                VALUES ('a','ref','sale',NULL,'test','2026-12-15',100,2,500,NULL)""")
        }
        db.execSQL("""INSERT INTO local_sale_documents VALUES
            ('a','sale','2026-12-15','INV-2',100,'cash',NULL,'{}','{}',500,NULL,NULL)""")
        assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
            db.execSQL("UPDATE local_sale_documents SET total_paise = 99 WHERE scope='a'")
        }
    }
}
