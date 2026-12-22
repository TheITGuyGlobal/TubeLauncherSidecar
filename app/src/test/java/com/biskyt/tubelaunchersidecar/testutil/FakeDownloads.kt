package com.biskyt.tubelaunchersidecar.testutil

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore.Downloads
import java.io.File
import org.robolectric.Robolectric

/** Android's Download folder. It answers only the query that BackupFiles makes: the files by name, newest first. */
class FakeDownloads : ContentProvider() {
    val names = mutableMapOf<Long, String>()
    private var next = 1L

    override fun onCreate() = true

    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?) =
        MatrixCursor(arrayOf(Downloads._ID, Downloads.DISPLAY_NAME)).apply {
            names.entries.sortedByDescending { it.value }.forEach { addRow(arrayOf<Any>(it.key, it.value)) }
        }

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        names[next] = values!!.getAsString(Downloads.DISPLAY_NAME)
        return ContentUris.withAppendedId(uri, next++)
    }

    override fun delete(uri: Uri, where: String?, args: Array<String>?) = if (names.remove(ContentUris.parseId(uri)) == null) 0 else 1

    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0

    override fun getType(uri: Uri): String? = null

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(File(context!!.cacheDir, "download-${uri.lastPathSegment}"), ParcelFileDescriptor.parseMode(mode))

    companion object {
        fun install(): FakeDownloads = Robolectric.buildContentProvider(FakeDownloads::class.java).create("media").get()
    }
}
