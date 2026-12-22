package com.biskyt.tubelaunchersidecar.testutil

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import androidx.tvprovider.media.tv.TvContractCompat
import org.robolectric.Robolectric
import org.robolectric.shadows.ShadowContentResolver

/** Android's Watch Next table, in memory. [writes] counts what the app changed. */
class FakeTvProvider : ContentProvider() {
    val rows = sortedMapOf<Long, ContentValues>()
    var writes = 0
    private var last = 0L

    override fun onCreate() = true
    override fun getType(uri: Uri): String? = null

    @Synchronized
    override fun query(uri: Uri, projection: Array<String>?, s: String?, a: Array<String>?, o: String?) = MatrixCursor(projection!!).apply {
        rows.forEach { (id, v) -> addRow(projection.map { if (it == "_id") id else v.get(it) ?: if (it == "browsable") 1 else null }) }
    }

    @Synchronized
    override fun insert(uri: Uri, values: ContentValues?): Uri {
        writes++
        rows[++last] = ContentValues(values)
        return ContentUris.withAppendedId(uri, last)
    }

    @Synchronized
    override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<String>?): Int {
        writes++
        rows.getValue(ContentUris.parseId(uri)).putAll(values)
        return 1
    }

    @Synchronized
    override fun delete(uri: Uri, s: String?, a: Array<String>?): Int {
        writes++
        return if (rows.remove(ContentUris.parseId(uri)) != null) 1 else 0
    }

    companion object {
        fun install(): FakeTvProvider = Robolectric.setupContentProvider(FakeTvProvider::class.java, TvContractCompat.AUTHORITY)
            .also { ShadowContentResolver.registerProviderInternal(TvContractCompat.AUTHORITY, it) }
    }
}
