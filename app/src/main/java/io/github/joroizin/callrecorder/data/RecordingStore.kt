package io.github.joroizin.callrecorder.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.media.MediaPlayer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import io.github.joroizin.callrecorder.audio.RecordingOutput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class CallKind { PHONE, VOIP }

enum class Direction { INCOMING, OUTGOING, UNKNOWN }

/** Where the audio of a recording came from. */
enum class Source {
    /** The microphone, through the accessibility service. */
    MIC,

    /** The call audio itself, through Shizuku. */
    DIRECT,
}

/**
 * A recording's audio, wherever it lives: the app's private storage or a document in the folder
 * the user chose. The system folder picker grants access to that folder (a persisted permission
 * on its tree URI), so no storage permission is needed for either.
 */
sealed interface RecordingFile {
    /** File name shown to the user and suggested when a copy is saved. */
    val displayName: String

    val sizeBytes: Long

    fun exists(): Boolean

    fun openInput(): InputStream?

    fun delete(): Boolean

    /** Renames the underlying file; returns the new store reference, or null when it failed. */
    fun renameTo(newName: String): String?

    /** A URI another app can be granted read access to. */
    fun shareUri(): Uri

    /** Points a player at the audio. */
    fun setDataSource(player: MediaPlayer)
}

data class Recording(
    val id: Long,
    val fileName: String,
    val displayName: String,
    val startedAt: Long,
    val durationMs: Long,
    val kind: CallKind,
    val direction: Direction,
    val number: String?,
    val name: String?,
    val sizeBytes: Long,
    /** Share of the recording during which Android reported our capture as silenced. */
    val silencedPercent: Int,
    val source: Source = Source.MIC,
) {
    val title: String
        get() = name?.takeIf { it.isNotBlank() }
            ?: number?.takeIf { it.isNotBlank() }
            ?: if (kind == CallKind.VOIP) "Internet call" else "Unknown number"
}

/**
 * Recordings live in app-private internal storage (filesDir/recordings) until the user picks a
 * folder; from then on new recordings are written into it through the persisted folder-picker
 * grant. The database's "file" column is a plain file name for private storage and a document
 * URI for a chosen folder. Recordings made in a folder that was switched away from stay
 * reachable: their grant is still held, so they are looked up there by name.
 */
class RecordingStore(
    private val context: Context,
    private val chosenTree: () -> String? = { null },
    private val pastTrees: () -> Set<String> = { emptySet() },
) {
    /** Private storage: where recordings go until a folder is chosen, and where older ones stay. */
    private val internalDir: File = File(context.filesDir, "recordings").apply { mkdirs() }

    /** A private file in internal storage. */
    private inner class InternalFile(private val file: File) : RecordingFile {
        override val displayName: String get() = file.name
        override val sizeBytes: Long get() = if (file.exists()) file.length() else 0L
        override fun exists(): Boolean = file.exists()
        override fun openInput(): InputStream? = runCatching { file.inputStream() }.getOrNull()
        override fun delete(): Boolean = !file.exists() || file.delete()
        override fun renameTo(newName: String): String? =
            if (file.renameTo(File(file.parentFile, newName))) newName else null
        override fun shareUri(): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        override fun setDataSource(player: MediaPlayer) = player.setDataSource(file.absolutePath)
    }

    /** A document in a folder the user picked, read and written through the folder's grant. */
    private inner class SafDoc(private val doc: Uri) : RecordingFile {
        private fun queryColumn(column: String): String? = runCatching {
            context.contentResolver.query(doc, arrayOf(column), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()

        override val displayName: String
            get() = queryColumn(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                ?: doc.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')
                ?: "recording.m4a"
        override val sizeBytes: Long
            get() = queryColumn(DocumentsContract.Document.COLUMN_SIZE)?.toLongOrNull() ?: 0L
        override fun exists(): Boolean = queryColumn(DocumentsContract.Document.COLUMN_DISPLAY_NAME) != null
        override fun openInput(): InputStream? =
            runCatching { context.contentResolver.openInputStream(doc) }.getOrNull()
        override fun delete(): Boolean = runCatching {
            DocumentsContract.deleteDocument(context.contentResolver, doc)
        }.getOrDefault(true)
        override fun renameTo(newName: String): String? = runCatching {
            DocumentsContract.renameDocument(context.contentResolver, doc, newName)?.toString()
        }.getOrNull()
        override fun shareUri(): Uri = doc
        override fun setDataSource(player: MediaPlayer) = player.setDataSource(context, doc)
    }

    /** Finds a recording's file, whichever place it was saved in. */
    private fun locate(ref: String): RecordingFile {
        if (ref.startsWith("content://")) {
            val doc = SafDoc(Uri.parse(ref))
            if (doc.exists()) return doc
            // The document is gone or its grant was lost; try the known folders by name.
            findByName(doc.displayName)?.let { return it }
            return doc
        }
        val internal = InternalFile(File(internalDir, ref))
        if (internal.exists()) return internal
        // Not private: written into a folder that has since been switched away from, by this or
        // an earlier version of the app. The grant on that folder is still held, so look it up.
        findByName(ref)?.let { return it }
        return internal
    }

    /** Searches the current and previous folders for a file called [name]. */
    private fun findByName(name: String?): RecordingFile? {
        if (name.isNullOrEmpty()) return null
        val trees = (listOfNotNull(chosenTree()) + pastTrees()).distinct()
        for (tree in trees) {
            findInTree(Uri.parse(tree), name)?.let { return SafDoc(it) }
        }
        return null
    }

    private fun findInTree(tree: Uri, name: String): Uri? = runCatching {
        val children =
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        context.contentResolver.query(
            children,
            arrayOf(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            ),
            null,
            null,
            null,
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(0) == name) {
                    return@runCatching DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(1))
                }
            }
            null
        }
    }.getOrNull()

    private val db = Db(context.applicationContext)
    private val _recordings = MutableStateFlow<List<Recording>>(emptyList())
    val recordings: StateFlow<List<Recording>> = _recordings

    init {
        db.writableDatabase // runs any pending schema change before the first query
        reload()
    }

    fun fileOf(recording: Recording) = locate(recording.fileName)

    /** Reserves a row and a destination for a recording that is about to start. */
    @Synchronized
    fun begin(startedAt: Long, kind: CallKind, source: Source = Source.MIC): Pair<Long, RecordingOutput> {
        val base = FILE_STAMP.format(Date(startedAt))
        var name = "$base.m4a"
        var n = 2
        while (nameTaken(name)) name = "${base}_${n++}.m4a"

        val tree = chosenTree()
        if (tree != null) {
            val created = runCatching { createInTree(Uri.parse(tree), name) }.getOrNull()
            if (created != null) {
                val (doc, pfd) = created
                try {
                    val id = insert(doc.toString(), startedAt, kind, source)
                    return id to RecordingOutput(document = pfd)
                } catch (e: Exception) {
                    runCatching { pfd.close() }
                    runCatching { DocumentsContract.deleteDocument(context.contentResolver, doc) }
                    throw e
                }
            }
            DiagLog.log("the chosen recordings folder is not writable; recording to private storage")
        }
        val id = insert(name, startedAt, kind, source)
        return id to RecordingOutput(file = File(internalDir, name))
    }

    private fun nameTaken(name: String): Boolean {
        if (File(internalDir, name).exists()) return true
        val tree = chosenTree() ?: return false
        return findInTree(Uri.parse(tree), name) != null
    }

    private fun createInTree(tree: Uri, name: String): Pair<Uri, ParcelFileDescriptor>? {
        val parent =
            DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val doc = DocumentsContract.createDocument(context.contentResolver, parent, "audio/mp4", name)
            ?: return null
        val pfd = context.contentResolver.openFileDescriptor(doc, "w")
        if (pfd == null) {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, doc) }
            return null
        }
        return doc to pfd
    }

    private fun insert(file: String, startedAt: Long, kind: CallKind, source: Source): Long =
        db.writableDatabase.insertOrThrow(TABLE, null, ContentValues().apply {
            put("file", file)
            put("started_at", startedAt)
            put("duration_ms", 0)
            put("kind", kind.name)
            put("direction", Direction.UNKNOWN.name)
            put("in_progress", 1)
            put("silenced", 0)
            put("source", source.name)
        })

    @Synchronized
    fun finish(id: Long, durationMs: Long, silencedPercent: Int) {
        db.writableDatabase.update(TABLE, ContentValues().apply {
            put("duration_ms", durationMs)
            put("silenced", silencedPercent)
            put("in_progress", 0)
        }, "id = ?", arrayOf(id.toString()))
        reload()
    }

    /** Attaches caller details and renames the file so shared copies carry a readable name. */
    @Synchronized
    fun setCallInfo(id: Long, direction: Direction, number: String?, name: String?) {
        val current = fileName(id) ?: return
        val values = ContentValues().apply {
            put("direction", direction.name)
            put("number", number)
            put("name", name)
        }
        val label = sanitize(name ?: number)
        if (label.isNotEmpty()) {
            val from = locate(current)
            val renamed = from.displayName.removeSuffix(".m4a") + "_$label.m4a"
            val newRef = from.renameTo(renamed)
            if (newRef != null) values.put("file", newRef)
        }
        db.writableDatabase.update(TABLE, values, "id = ?", arrayOf(id.toString()))
        reload()
    }

    @Synchronized
    fun delete(id: Long) {
        deleteRow(id)
        reload()
    }

    /** Deletes every finished recording that started before [cutoff]; returns how many. */
    @Synchronized
    fun deleteOlderThan(cutoff: Long): Int {
        val expired = ArrayList<Long>()
        db.readableDatabase.rawQuery(
            "SELECT id FROM $TABLE WHERE in_progress = 0 AND started_at < ?",
            arrayOf(cutoff.toString()),
        ).use { c ->
            while (c.moveToNext()) expired += c.getLong(0)
        }
        if (expired.isEmpty()) return 0
        expired.forEach { deleteRow(it) }
        reload()
        return expired.size
    }

    private fun deleteRow(id: Long) {
        fileName(id)?.let { locate(it).delete() }
        db.writableDatabase.delete(TABLE, "id = ?", arrayOf(id.toString()))
    }

    @Synchronized
    fun removeUnfinished() {
        val stale = ArrayList<Long>()
        db.readableDatabase.rawQuery("SELECT id FROM $TABLE WHERE in_progress = 1", null).use { c ->
            while (c.moveToNext()) stale += c.getLong(0)
        }
        stale.forEach { delete(it) }
    }

    private fun fileName(id: Long): String? =
        db.readableDatabase.rawQuery("SELECT file FROM $TABLE WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private fun reload() {
        val list = ArrayList<Recording>()
        db.readableDatabase.rawQuery(
            "SELECT id, file, started_at, duration_ms, kind, direction, number, name, silenced, source " +
                "FROM $TABLE WHERE in_progress = 0 ORDER BY started_at DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val file = c.getString(1)
                val located = locate(file)
                list += Recording(
                    id = c.getLong(0),
                    fileName = file,
                    displayName = located.displayName,
                    startedAt = c.getLong(2),
                    durationMs = c.getLong(3),
                    kind = runCatching { CallKind.valueOf(c.getString(4)) }.getOrDefault(CallKind.PHONE),
                    direction = runCatching { Direction.valueOf(c.getString(5)) }.getOrDefault(Direction.UNKNOWN),
                    number = c.getString(6),
                    name = c.getString(7),
                    sizeBytes = located.sizeBytes,
                    silencedPercent = c.getInt(8),
                    source = runCatching { Source.valueOf(c.getString(9)) }.getOrDefault(Source.MIC),
                )
            }
        }
        _recordings.value = list
    }

    private fun sanitize(label: String?): String =
        label.orEmpty()
            .map { if (it.isLetterOrDigit() || it in " +-.") it else '_' }
            .joinToString("")
            .trim()
            .take(40)

    private class Db(context: Context) : SQLiteOpenHelper(context, "recordings.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE $TABLE (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "file TEXT NOT NULL, " +
                    "started_at INTEGER NOT NULL, " +
                    "duration_ms INTEGER NOT NULL, " +
                    "kind TEXT NOT NULL, " +
                    "direction TEXT NOT NULL, " +
                    "number TEXT, " +
                    "name TEXT, " +
                    "silenced INTEGER NOT NULL, " +
                    "in_progress INTEGER NOT NULL, " +
                    "source TEXT NOT NULL DEFAULT 'MIC')"
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

        /**
         * The "source" column arrived after 1.1. It is added here instead of through a version
         * bump so that an older build can still open the database (SQLite refuses to open a
         * database with a higher version, and the old code simply ignores the extra column).
         */
        override fun onOpen(db: SQLiteDatabase) {
            if (db.isReadOnly) return
            val hasSource = db.rawQuery("PRAGMA table_info($TABLE)", null).use { c ->
                val name = c.getColumnIndexOrThrow("name")
                generateSequence { if (c.moveToNext()) c.getString(name) else null }.any { it == "source" }
            }
            if (!hasSource) db.execSQL("ALTER TABLE $TABLE ADD COLUMN source TEXT NOT NULL DEFAULT 'MIC'")
        }
    }

    private companion object {
        const val TABLE = "recordings"
        val FILE_STAMP = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
    }
}
