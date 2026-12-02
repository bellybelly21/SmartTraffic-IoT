package com.example.smarttraffic

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class PendingEvent(
    val id: Long,
    val uid: String,
    val accion: String,
    val valor: String,
    val createdAtMs: Long
)

/**
 * Cola persistente offline en SQLite con cifrado AES-256-GCM en reposo (Android Keystore)
 * y cuota máxima FIFO de 500 eventos.
 */
class OfflineDbHelper(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    companion object {
        const val DB_NAME = "smarttraffic_cache.db"
        const val DB_VERSION = 2
        const val MAX_PENDING_EVENTS = 500
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE pending_events (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                uid_enc TEXT NOT NULL,
                accion TEXT NOT NULL,
                valor_enc TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS pending_events")
        onCreate(db)
    }

    @Synchronized
    fun insertEvent(uid: String, accion: String, valor: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (countPending() >= MAX_PENDING_EVENTS) {
                db.execSQL(
                    "DELETE FROM pending_events WHERE id = (SELECT MIN(id) FROM pending_events)"
                )
            }
            val values = ContentValues().apply {
                put("uid_enc", CryptoHelper.encrypt(uid))
                put("accion", accion)
                put("valor_enc", CryptoHelper.encrypt(valor))
                put("created_at_ms", System.currentTimeMillis())
            }
            db.insert("pending_events", null, values)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun getPendingEvents(): List<PendingEvent> {
        val events = mutableListOf<PendingEvent>()
        val corruptIds = mutableListOf<Long>()
        readableDatabase.rawQuery(
            "SELECT id, uid_enc, accion, valor_enc, created_at_ms FROM pending_events ORDER BY created_at_ms ASC, id ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                try {
                    events.add(
                        PendingEvent(
                            id = id,
                            uid = CryptoHelper.decrypt(c.getString(1)),
                            accion = c.getString(2),
                            valor = CryptoHelper.decrypt(c.getString(3)),
                            createdAtMs = c.getLong(4)
                        )
                    )
                } catch (_: Exception) {
                    corruptIds.add(id)
                }
            }
        }
        for (id in corruptIds) {
            deleteEvent(id)
        }
        return events
    }

    @Synchronized
    fun countPending(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM pending_events", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    @Synchronized
    fun deleteEvent(id: Long) {
        writableDatabase.delete("pending_events", "id = ?", arrayOf(id.toString()))
    }
}