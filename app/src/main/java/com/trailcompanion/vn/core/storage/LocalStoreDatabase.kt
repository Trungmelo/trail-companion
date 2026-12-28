package com.trailcompanion.vn.core.storage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.trailcompanion.vn.core.model.CapturedPhotoRecord
import com.trailcompanion.vn.core.model.ContactBuddy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class QueuedMqttPacket(
    val id: Long,
    val topic: String,
    val encryptedPayload: String,
    val retained: Boolean
)

/**
 * Cơ sở dữ liệu SQLite nội bộ gọn nhẹ (không phụ thuộc KAPT/KSP để tránh lỗi build và tối ưu máy yếu):
 * - Hàng đợi Offline (Outbox) gửi bù tọa độ/cảnh báo khi có sóng lại
 * - Nhật ký ảnh chụp kèm tọa độ, cao độ & nhãn AI
 * - Danh sách bạn đồng hành lưu từ Danh bạ
 */
class LocalStoreDatabase(context: Context) :
    SQLiteOpenHelper(context, "trail_companion_vn.db", null, 1) {

    private val json = Json { ignoreUnknownKeys = true }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE offline_outbox (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                topic TEXT NOT NULL,
                encrypted_payload TEXT NOT NULL,
                retained INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE captured_photos (
                id TEXT PRIMARY KEY,
                payload_json TEXT NOT NULL,
                captured_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE contact_buddies (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                phone TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS offline_outbox")
        db.execSQL("DROP TABLE IF EXISTS captured_photos")
        db.execSQL("DROP TABLE IF EXISTS contact_buddies")
        onCreate(db)
    }

    suspend fun enqueueOfflinePacket(topic: String, encryptedPayload: String, retained: Boolean) =
        withContext(Dispatchers.IO) {
            val values = ContentValues().apply {
                put("topic", topic)
                put("encrypted_payload", encryptedPayload)
                put("retained", if (retained) 1 else 0)
                put("created_at", System.currentTimeMillis())
            }
            writableDatabase.insert("offline_outbox", null, values)
            // Giới hạn tối đa 300 bản tin gần nhất khi mất sóng dài để không đầy bộ nhớ
            writableDatabase.execSQL(
                """
                DELETE FROM offline_outbox WHERE id NOT IN (
                    SELECT id FROM offline_outbox ORDER BY id DESC LIMIT 300
                )
                """.trimIndent()
            )
        }

    suspend fun peekOfflinePackets(limit: Int = 50): List<QueuedMqttPacket> =
        withContext(Dispatchers.IO) {
            val items = mutableListOf<QueuedMqttPacket>()
            readableDatabase.rawQuery(
                "SELECT id, topic, encrypted_payload, retained FROM offline_outbox ORDER BY id ASC LIMIT ?",
                arrayOf(limit.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    items.add(
                        QueuedMqttPacket(
                            id = cursor.getLong(0),
                            topic = cursor.getString(1),
                            encryptedPayload = cursor.getString(2),
                            retained = cursor.getInt(3) == 1
                        )
                    )
                }
            }
            items
        }

    suspend fun deleteOfflinePacket(id: Long) = withContext(Dispatchers.IO) {
        writableDatabase.delete("offline_outbox", "id = ?", arrayOf(id.toString()))
    }

    suspend fun countOfflinePackets(): Int = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM offline_outbox", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    suspend fun savePhotoRecord(record: CapturedPhotoRecord) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("id", record.id)
            put("payload_json", json.encodeToString(record))
            put("captured_at", record.capturedAtMs)
        }
        writableDatabase.insertWithOnConflict(
            "captured_photos",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    suspend fun loadPhotoRecords(): List<CapturedPhotoRecord> = withContext(Dispatchers.IO) {
        val list = mutableListOf<CapturedPhotoRecord>()
        readableDatabase.rawQuery(
            "SELECT payload_json FROM captured_photos ORDER BY captured_at DESC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                runCatching {
                    json.decodeFromString<CapturedPhotoRecord>(cursor.getString(0))
                }.getOrNull()?.let { list.add(it) }
            }
        }
        list
    }

    suspend fun saveBuddy(buddy: ContactBuddy) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("id", buddy.id)
            put("name", buddy.name)
            put("phone", buddy.phoneNumber)
        }
        writableDatabase.insertWithOnConflict(
            "contact_buddies",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    suspend fun loadBuddies(): List<ContactBuddy> = withContext(Dispatchers.IO) {
        val list = mutableListOf<ContactBuddy>()
        readableDatabase.rawQuery(
            "SELECT id, name, phone FROM contact_buddies ORDER BY name ASC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(
                    ContactBuddy(
                        id = cursor.getString(0),
                        name = cursor.getString(1),
                        phoneNumber = cursor.getString(2)
                    )
                )
            }
        }
        list
    }

    suspend fun deleteBuddy(id: String) = withContext(Dispatchers.IO) {
        writableDatabase.delete("contact_buddies", "id = ?", arrayOf(id))
    }
}
