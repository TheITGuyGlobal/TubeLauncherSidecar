package com.biskyt.tubelaunchersidecar

import android.app.backup.BackupManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore.Downloads
import android.util.AtomicFile
import androidx.annotation.RequiresApi
import com.biskyt.tubelaunchersidecar.core.Backup
import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Where backups go, as in MyPodPlayer:
 * - The latest one is in the app's own files. Android's backup copies only that folder to the user's Google account
 *   (`res/xml/data_extraction_rules.xml`), and gives it to a new install.
 * - A copy for each day is in Download/TubeLauncherSidecar, the newest [KEEP] of them. Before Android 10, they are in
 *   the app's own folder on the TV's storage.
 *
 * Both hold the YouTube sign-in, so that a restore needs no new one.
 */
class BackupFiles(private val context: Context) {
    private val resolver get() = context.contentResolver
    private val latest = File(context.filesDir, "backup/latest.json")

    private val lock = Mutex()
    private var known: Backup? = null

    /** The latest backup, or null when there is none that the app can read. */
    suspend fun latest(): Backup? = lock.withLock {
        withContext(Dispatchers.IO) {
            if (known == null && latest.exists()) {
                known = try {
                    Backup.parse(latest.readText())
                } catch (_: IOException) {
                    null
                }
            }
            known
        }
    }

    suspend fun save(backup: Backup) = lock.withLock { withContext(Dispatchers.IO) { write(backup) } }

    private fun write(backup: Backup) {
        val bytes = backup.toJson().toByteArray()
        latest.parentFile?.mkdirs()
        val file = AtomicFile(latest)
        val out = file.startWrite()
        try {
            out.write(bytes)
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
        known = backup
        BackupManager(context).dataChanged()
        copy("$PREFIX${LocalDate.now()}.json", bytes)
    }

    /** The TV's file storage says no in several ways, and none of them may stop the app. */
    @Suppress("TooGenericExceptionCaught")
    private fun copy(name: String, bytes: ByteArray) = try {
        saveCopy(name, bytes)
    } catch (e: RuntimeException) {
        throw IOException("The TV did not save the copy in Download: ${e.message}", e)
    }

    suspend fun read(uri: Uri): Backup = withContext(Dispatchers.IO) {
        val text = try {
            resolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
        } catch (e: SecurityException) {
            throw IOException("Android does not let the app read this file", e)
        }
        Backup.parse(text ?: throw IOException("The file does not open"))
    }

    private fun saveCopy(name: String, bytes: ByteArray) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveDownload(name, bytes)
        } else {
            val folder = File(context.getExternalFilesDir(null) ?: return, "backups").apply { mkdirs() }
            File(folder, name).writeBytes(bytes)
            folder.listFiles { f -> f.name.startsWith(PREFIX) }?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
        }
    }

    /** Android shows the app only the files that this install made. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveDownload(name: String, bytes: ByteArray) {
        val before = downloads()
        val new = ContentValues().apply {
            put(Downloads.DISPLAY_NAME, name)
            put(Downloads.MIME_TYPE, "application/json")
            put(Downloads.RELATIVE_PATH, FOLDER)
        }
        val uri = before.firstOrNull { it.second == name }?.first ?: resolver.insert(Downloads.EXTERNAL_CONTENT_URI, new)
        val out = uri?.let { resolver.openOutputStream(it, "wt") } ?: throw IOException("Android did not make the file in Download")
        out.use { it.write(bytes) }
        downloads().drop(KEEP).forEach { resolver.delete(it.first, null, null) }
    }

    /** This install's copies, newest first. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun downloads(): List<Pair<Uri, String>> = resolver.query(
        Downloads.EXTERNAL_CONTENT_URI,
        arrayOf(Downloads._ID, Downloads.DISPLAY_NAME),
        "${Downloads.RELATIVE_PATH} = ? AND ${Downloads.DISPLAY_NAME} LIKE ?",
        arrayOf(FOLDER, "$PREFIX%"),
        "${Downloads.DISPLAY_NAME} DESC"
    )?.use { c ->
        buildList { while (c.moveToNext()) add(ContentUris.withAppendedId(Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)) to c.getString(1)) }
    }.orEmpty()

    companion object {
        private const val KEEP = 5
        private const val PREFIX = "tubelaunchersidecar-backup-"
        val FOLDER = "${Environment.DIRECTORY_DOWNLOADS}/TubeLauncherSidecar/"

        /** Where a file picker opens. */
        val pickerStart: Uri =
            DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:${FOLDER.trimEnd('/')}")
    }
}
