package io.github.jackbauertv24droid.codedrop

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Something to deliver: an SMS, or a status message about this phone. */
class Message(val id: Long, val isSms: Boolean, val sender: String, val text: String, val sim: String, val time: Long, val tries: Int, val nextTry: Long)

/** Everything received, and the waiting line for Bark. Private to this app. */
class Store(ctx: Context) : SQLiteOpenHelper(ctx, "messages.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE messages(id INTEGER PRIMARY KEY AUTOINCREMENT, is_sms INTEGER NOT NULL, sender TEXT NOT NULL, body TEXT NOT NULL, " +
                "sim TEXT NOT NULL, time INTEGER NOT NULL, tries INTEGER NOT NULL DEFAULT 0, next_try INTEGER NOT NULL DEFAULT 0, delivered INTEGER)",
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit

    fun addSms(sender: String, text: String, sim: String, time: Long) = add(true, sender, text, sim, time)
    fun addStatus(title: String, details: String, time: Long) = add(false, title, details, "", time)

    private fun add(isSms: Boolean, sender: String, text: String, sim: String, time: Long): Long =
        writableDatabase.insertOrThrow("messages", null, ContentValues().apply {
            put("is_sms", if (isSms) 1 else 0)
            put("sender", sender)
            put("body", text)
            put("sim", sim)
            put("time", time)
        })

    /** Not delivered yet: SMS before status messages, oldest first. */
    fun waiting(): List<Message> =
        readableDatabase.rawQuery("SELECT id,is_sms,sender,body,sim,time,tries,next_try FROM messages WHERE delivered IS NULL ORDER BY is_sms DESC, id LIMIT 200", null)
            .use { c -> buildList { while (c.moveToNext()) add(read(c)) } }

    private fun read(c: Cursor) = Message(c.getLong(0), c.getInt(1) == 1, c.getString(2), c.getString(3), c.getString(4), c.getLong(5), c.getInt(6), c.getLong(7))

    fun waitingCount() = number("SELECT COUNT(*) FROM messages WHERE delivered IS NULL AND is_sms=1") ?: 0
    fun lastSmsTime() = number("SELECT MAX(time) FROM messages WHERE is_sms=1")
    fun lastDeliveredTime() = number("SELECT MAX(delivered) FROM messages WHERE is_sms=1")

    private fun number(sql: String): Long? = readableDatabase.rawQuery(sql, null).use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }

    fun delivered(id: Long, now: Long) = writableDatabase.execSQL("UPDATE messages SET delivered=? WHERE id=?", arrayOf<Any>(now, id))
    fun failed(id: Long, nextTry: Long) = writableDatabase.execSQL("UPDATE messages SET tries=tries+1, next_try=? WHERE id=?", arrayOf<Any>(nextTry, id))

    /** Everything waits for the same time: the pause for the message with the fewest tries. In one step, so that no new SMS comes between. */
    fun allFailed(now: Long, pause: (tries: Int) -> Long): Long {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val p = pause((number("SELECT MIN(tries) FROM messages WHERE delivered IS NULL") ?: 0).toInt())
            db.execSQL("UPDATE messages SET tries=tries+1, next_try=? WHERE delivered IS NULL", arrayOf<Any>(now + p))
            db.setTransactionSuccessful()
            return p
        } finally {
            db.endTransaction()
        }
    }

    /** Forgets what was delivered more than 30 days ago. Undelivered messages are kept. */
    fun purge(now: Long) = writableDatabase.execSQL("DELETE FROM messages WHERE delivered < ?", arrayOf<Any>(now - 30L * 24 * 3600 * 1000))
}
