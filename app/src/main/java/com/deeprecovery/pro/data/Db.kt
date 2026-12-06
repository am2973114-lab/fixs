package com.deeprecovery.pro.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

data class FoundFile(
    val id: Long = 0,
    val sessionId: Long,
    val path: String,
    val name: String,
    val kind: String,      // PHOTO | VIDEO
    val origin: String,    // GENERAL | YOUTUBE
    val state: String,     // TRASHED | BACKUP | THUMBNAIL | LEFTOVER | TEMP
    val ytType: String,    // "" | VIDEO | THUMBNAIL | TEMP
    val format: String,
    val mime: String,
    val size: Long,
    val modified: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val viaShell: Boolean,
    val uri: String,
    val source: String
)

data class ScanSession(
    val id: Long = 0,
    val mode: String,
    val startedAt: Long,
    val endedAt: Long = 0,
    val status: String,
    val scanned: Long = 0,
    val photos: Int = 0,
    val videos: Int = 0,
    val youtube: Int = 0,
    val doneUnits: String = "",
    val note: String = ""
)

data class RecoveredFile(
    val id: Long = 0,
    val name: String,
    val originalPath: String,
    val uri: String,
    val kind: String,
    val size: Long,
    val time: Long
)

private fun Cursor.str(n: String): String = getString(getColumnIndexOrThrow(n)) ?: ""
private fun Cursor.lng(n: String): Long = getLong(getColumnIndexOrThrow(n))
private fun Cursor.int(n: String): Int = getInt(getColumnIndexOrThrow(n))

private fun foundOf(c: Cursor) = FoundFile(
    id = c.lng("id"), sessionId = c.lng("sessionId"), path = c.str("path"), name = c.str("name"),
    kind = c.str("kind"), origin = c.str("origin"), state = c.str("state"), ytType = c.str("ytType"),
    format = c.str("format"), mime = c.str("mime"), size = c.lng("size"), modified = c.lng("modified"),
    width = c.int("width"), height = c.int("height"), durationMs = c.lng("durationMs"),
    viaShell = c.int("viaShell") == 1, uri = c.str("uri"), source = c.str("source")
)

private fun foundValues(f: FoundFile) = ContentValues().apply {
    put("sessionId", f.sessionId); put("path", f.path); put("name", f.name); put("kind", f.kind)
    put("origin", f.origin); put("state", f.state); put("ytType", f.ytType); put("format", f.format)
    put("mime", f.mime); put("size", f.size); put("modified", f.modified); put("width", f.width)
    put("height", f.height); put("durationMs", f.durationMs); put("viaShell", if (f.viaShell) 1 else 0)
    put("uri", f.uri); put("source", f.source)
}

private fun sessionOf(c: Cursor) = ScanSession(
    id = c.lng("id"), mode = c.str("mode"), startedAt = c.lng("startedAt"), endedAt = c.lng("endedAt"),
    status = c.str("status"), scanned = c.lng("scanned"), photos = c.int("photos"), videos = c.int("videos"),
    youtube = c.int("youtube"), doneUnits = c.str("doneUnits"), note = c.str("note")
)

private fun sessionValues(s: ScanSession) = ContentValues().apply {
    put("mode", s.mode); put("startedAt", s.startedAt); put("endedAt", s.endedAt); put("status", s.status)
    put("scanned", s.scanned); put("photos", s.photos); put("videos", s.videos); put("youtube", s.youtube)
    put("doneUnits", s.doneUnits); put("note", s.note)
}

private fun recoveredOf(c: Cursor) = RecoveredFile(
    id = c.lng("id"), name = c.str("name"), originalPath = c.str("originalPath"), uri = c.str("uri"),
    kind = c.str("kind"), size = c.lng("size"), time = c.lng("time")
)

/** طبقة SQLite مباشرة (بدون Room/KSP) بنفس واجهة DAO السابقة. */
class AppDb private constructor(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "deeprecovery.db", null, 1) {
    private val foundTick = MutableStateFlow(0)
    private val sessionTick = MutableStateFlow(0)
    private val recoveredTick = MutableStateFlow(0)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE found (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, sessionId INTEGER NOT NULL, " +
                "path TEXT NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL, origin TEXT NOT NULL, state TEXT NOT NULL, " +
                "ytType TEXT NOT NULL, format TEXT NOT NULL, mime TEXT NOT NULL, size INTEGER NOT NULL, " +
                "modified INTEGER NOT NULL, width INTEGER NOT NULL, height INTEGER NOT NULL, durationMs INTEGER NOT NULL, " +
                "viaShell INTEGER NOT NULL, uri TEXT NOT NULL, source TEXT NOT NULL)"
        )
        db.execSQL("CREATE UNIQUE INDEX idx_found_path ON found(path)")
        db.execSQL(
            "CREATE TABLE sessions (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, mode TEXT NOT NULL, " +
                "startedAt INTEGER NOT NULL, endedAt INTEGER NOT NULL, status TEXT NOT NULL, scanned INTEGER NOT NULL, " +
                "photos INTEGER NOT NULL, videos INTEGER NOT NULL, youtube INTEGER NOT NULL, doneUnits TEXT NOT NULL, " +
                "note TEXT NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE recovered (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, " +
                "originalPath TEXT NOT NULL, uri TEXT NOT NULL, kind TEXT NOT NULL, size INTEGER NOT NULL, time INTEGER NOT NULL)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS found")
        db.execSQL("DROP TABLE IF EXISTS sessions")
        db.execSQL("DROP TABLE IF EXISTS recovered")
        onCreate(db)
    }

    inner class FoundDao {
        suspend fun insertAll(items: List<FoundFile>) {
            withContext(Dispatchers.IO) {
                val db = writableDatabase
                db.beginTransaction()
                try {
                    for (f in items) db.insertWithOnConflict("found", null, foundValues(f), SQLiteDatabase.CONFLICT_IGNORE)
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                foundTick.value = foundTick.value + 1
            }
        }

        private fun query(where: String, args: Array<String>?): List<FoundFile> =
            readableDatabase.query("found", null, where, args, null, null, "modified DESC").use { c ->
                val out = ArrayList<FoundFile>(c.count)
                while (c.moveToNext()) out.add(foundOf(c))
                out
            }

        fun general(kind: String): Flow<List<FoundFile>> =
            foundTick.map { query("kind=? AND origin='GENERAL'", arrayOf(kind)) }.flowOn(Dispatchers.IO)

        fun youtube(): Flow<List<FoundFile>> =
            foundTick.map { query("origin='YOUTUBE'", null) }.flowOn(Dispatchers.IO)

        suspend fun byId(id: Long): FoundFile? = withContext(Dispatchers.IO) {
            readableDatabase.query("found", null, "id=?", arrayOf(id.toString()), null, null, null).use { c ->
                if (c.moveToFirst()) foundOf(c) else null
            }
        }

        suspend fun countGeneral(kind: String): Int = withContext(Dispatchers.IO) {
            DatabaseUtils.queryNumEntries(readableDatabase, "found", "kind=? AND origin='GENERAL'", arrayOf(kind)).toInt()
        }

        suspend fun countYoutube(): Int = withContext(Dispatchers.IO) {
            DatabaseUtils.queryNumEntries(readableDatabase, "found", "origin='YOUTUBE'").toInt()
        }

        suspend fun clearKind(kind: String) {
            withContext(Dispatchers.IO) {
                writableDatabase.delete("found", "kind=? AND origin='GENERAL'", arrayOf(kind))
                foundTick.value = foundTick.value + 1
            }
        }

        suspend fun clearYoutube() {
            withContext(Dispatchers.IO) {
                writableDatabase.delete("found", "origin='YOUTUBE'", null)
                foundTick.value = foundTick.value + 1
            }
        }

        suspend fun clearAll() {
            withContext(Dispatchers.IO) {
                writableDatabase.delete("found", null, null)
                foundTick.value = foundTick.value + 1
            }
        }
    }

    inner class SessionDao {
        suspend fun insert(s: ScanSession): Long = withContext(Dispatchers.IO) {
            val id = writableDatabase.insert("sessions", null, sessionValues(s))
            sessionTick.value = sessionTick.value + 1
            id
        }

        suspend fun update(s: ScanSession) {
            withContext(Dispatchers.IO) {
                writableDatabase.update("sessions", sessionValues(s), "id=?", arrayOf(s.id.toString()))
                sessionTick.value = sessionTick.value + 1
            }
        }

        suspend fun byId(id: Long): ScanSession? = withContext(Dispatchers.IO) {
            readableDatabase.query("sessions", null, "id=?", arrayOf(id.toString()), null, null, null).use { c ->
                if (c.moveToFirst()) sessionOf(c) else null
            }
        }

        fun all(): Flow<List<ScanSession>> = sessionTick.map {
            readableDatabase.query("sessions", null, null, null, null, null, "id DESC").use { c ->
                val out = ArrayList<ScanSession>(c.count)
                while (c.moveToNext()) out.add(sessionOf(c))
                out
            }
        }.flowOn(Dispatchers.IO)

        suspend fun markInterrupted() {
            withContext(Dispatchers.IO) {
                writableDatabase.execSQL("UPDATE sessions SET status='INTERRUPTED' WHERE status IN ('RUNNING','PAUSED')")
                sessionTick.value = sessionTick.value + 1
            }
        }

        suspend fun progress(id: Long, done: String, scanned: Long) {
            withContext(Dispatchers.IO) {
                writableDatabase.execSQL(
                    "UPDATE sessions SET doneUnits=?, scanned=? WHERE id=?",
                    arrayOf<Any?>(done, scanned, id)
                )
            }
        }
    }

    inner class RecoveredDao {
        suspend fun insert(r: RecoveredFile): Long = withContext(Dispatchers.IO) {
            val cv = ContentValues().apply {
                put("name", r.name); put("originalPath", r.originalPath); put("uri", r.uri)
                put("kind", r.kind); put("size", r.size); put("time", r.time)
            }
            val id = writableDatabase.insert("recovered", null, cv)
            recoveredTick.value = recoveredTick.value + 1
            id
        }

        fun all(): Flow<List<RecoveredFile>> = recoveredTick.map {
            readableDatabase.query("recovered", null, null, null, null, null, "time DESC").use { c ->
                val out = ArrayList<RecoveredFile>(c.count)
                while (c.moveToNext()) out.add(recoveredOf(c))
                out
            }
        }.flowOn(Dispatchers.IO)

        suspend fun delete(id: Long) {
            withContext(Dispatchers.IO) {
                writableDatabase.delete("recovered", "id=?", arrayOf(id.toString()))
                recoveredTick.value = recoveredTick.value + 1
            }
        }
    }

    private val foundDao = FoundDao()
    private val sessionDao = SessionDao()
    private val recoveredDao = RecoveredDao()

    fun found(): FoundDao = foundDao
    fun sessions(): SessionDao = sessionDao
    fun recovered(): RecoveredDao = recoveredDao

    companion object {
        @Volatile private var inst: AppDb? = null
        fun get(c: Context): AppDb = inst ?: synchronized(this) {
            inst ?: AppDb(c.applicationContext).also { inst = it }
        }
    }
}
