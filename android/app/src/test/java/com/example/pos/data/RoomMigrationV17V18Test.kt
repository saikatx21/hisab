package com.example.pos.data

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class RoomMigrationV17V18Test {
    @Test
    fun roomOpensV17SchemaAndPreservesDocumentsWhileQuarantiningUnsequencedOutboxRows() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val databaseName = "migration-v17-v18.db"
        val databaseFile = app.getDatabasePath(databaseName)
        databaseFile.parentFile?.mkdirs()
        databaseFile.delete()

        try {
            createVersion17Database(databaseFile)

            val room = PosDb.open(app, databaseName)
            try {
                val dao = room.dao()
                val savedSale = dao.localSaleDocument("company-a", "legacy-sale")
                assertNotNull(savedSale)
                assertEquals("INV-1", savedSale?.documentNumber)
                assertEquals(5000L, savedSale?.totalPaise)

                val outbox = room.openHelper.readableDatabase.query(
                    "SELECT status, last_error_code FROM local_sale_verification_outbox " +
                        "WHERE scope = 'company-a' AND client_ref = 'legacy-sale'",
                )
                outbox.use {
                    assertTrue(it.moveToFirst())
                    assertEquals("unsequenced_legacy", it.getString(0))
                    assertEquals("unsequenced_legacy", it.getString(1))
                }

                val addedColumns = room.openHelper.readableDatabase.query(
                    "SELECT device_id, device_sequence FROM local_sale_documents " +
                        "WHERE scope = 'company-a' AND client_ref = 'legacy-sale'",
                )
                addedColumns.use {
                    assertTrue(it.moveToFirst())
                    assertTrue(it.isNull(0))
                    assertTrue(it.isNull(1))
                }
            } finally {
                room.close()
            }
        } finally {
            databaseFile.delete()
        }
    }

    private fun createVersion17Database(databaseFile: File) {
        val schemaFile = listOf(
            File("schemas/com.example.pos.data.PosDb/17.json"),
            File("app/schemas/com.example.pos.data.PosDb/17.json"),
            File("../android/app/schemas/com.example.pos.data.PosDb/17.json"),
        ).firstOrNull(File::isFile)
        requireNotNull(schemaFile) { "Room schema 17 was not found from ${File(".").absolutePath}" }

        val schema = JSONObject(schemaFile.readText()).getJSONObject("database")
        val database = SQLiteDatabase.openOrCreateDatabase(databaseFile, null)
        try {
            val entities = schema.getJSONArray("entities")
            for (entityIndex in 0 until entities.length()) {
                val entity = entities.getJSONObject(entityIndex)
                val tableName = entity.getString("tableName")
                val placeholder = "`${'$'}{TABLE_NAME}`"
                database.execSQL(entity.getString("createSql").replace(placeholder, "`$tableName`"))

                val indices = entity.optJSONArray("indices") ?: continue
                for (index in 0 until indices.length()) {
                    database.execSQL(
                        indices.getJSONObject(index).getString("createSql")
                            .replace(placeholder, "`$tableName`"),
                    )
                }
            }

            val setupQueries = schema.getJSONArray("setupQueries")
            for (index in 0 until setupQueries.length()) {
                database.execSQL(setupQueries.getString(index))
            }
            database.execSQL(
                """INSERT INTO local_sale_documents (
                    scope, client_ref, business_date, document_number, total_paise,
                    payment_mode, party_id, source_json, calculation_json, created_at_millis
                ) VALUES ('company-a', 'legacy-sale', '2026-12-17', 'INV-1', 5000,
                    'cash', NULL, '{}', '{}', 1000)""",
            )
            database.execSQL(
                """INSERT INTO local_sale_verification_outbox (
                    scope, client_ref, business_date, created_at_millis, status, attempt_count
                ) VALUES ('company-a', 'legacy-sale', '2026-12-17', 1000, 'pending', 0)""",
            )
            database.version = 17
        } finally {
            database.close()
        }
    }
}
