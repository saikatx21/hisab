package com.example.pos.data

import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class RoomMigrationV18V19Test {
    @Test
    fun roomMigratesV18AndEnforcesCompanyScopedEffectiveRateKeys() {
        val app = RuntimeEnvironment.getApplication()
        val name = "migration-v18-v19.db"
        val file = app.getDatabasePath(name)
        file.parentFile?.mkdirs()
        file.delete()
        try {
            createVersion18Database(file)
            val room = PosDb.open(app, name)
            try {
                val db = room.openHelper.writableDatabase
                assertEquals("opening a v18 database applies every migration through the current schema", 39, db.version)
                db.execSQL("INSERT INTO local_product_gst_rates (scope, product_id, gst_rate_bps, effective_from) VALUES ('company-a', 'tea', 1800, '2026-01-01')")
                val cursor = db.query("SELECT gst_rate_bps FROM local_product_gst_rates WHERE scope = 'company-a' AND product_id = 'tea' AND effective_from = '2026-01-01'")
                cursor.use { assertTrue(it.moveToFirst()); assertEquals(1800, it.getInt(0)) }
                var duplicateRejected = false
                try { db.execSQL("INSERT INTO local_product_gst_rates (scope, product_id, gst_rate_bps, effective_from) VALUES ('company-a', 'tea', 500, '2026-01-01')") } catch (_: Exception) { duplicateRejected = true }
                assertTrue("duplicate effective date must be rejected", duplicateRejected)
                db.execSQL("INSERT INTO local_product_gst_rates (scope, product_id, gst_rate_bps, effective_from) VALUES ('company-b', 'tea', 500, '2026-01-01')")
                db.query("SELECT gst_rate_bps FROM local_product_gst_rates WHERE scope = 'company-a' AND product_id = 'tea' AND effective_from = '2026-01-01'").use {
                    assertEquals(1, it.count)
                    assertTrue(it.moveToFirst())
                    assertEquals(1800, it.getInt(0))
                }
            } finally { room.close() }
        } finally { file.delete() }
    }

    private fun createVersion18Database(file: File) {
        val schemaFile = listOf(File("schemas/com.example.pos.data.PosDb/18.json"), File("app/schemas/com.example.pos.data.PosDb/18.json"), File("../android/app/schemas/com.example.pos.data.PosDb/18.json")).firstOrNull(File::isFile)
        requireNotNull(schemaFile) { "Room schema 18 was not found" }
        val schema = org.json.JSONObject(schemaFile.readText()).getJSONObject("database")
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            val entities = schema.getJSONArray("entities")
            val placeholder = String(charArrayOf('`', '$', '{', 'T', 'A', 'B', 'L', 'E', '_', 'N', 'A', 'M', 'E', '}', '`'))
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                db.execSQL(entity.getString("createSql").replace(placeholder, "`" + table + "`"))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) db.execSQL(indices.getJSONObject(j).getString("createSql").replace(placeholder, "`" + table + "`"))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.version = 18
        } finally { db.close() }
    }
}
