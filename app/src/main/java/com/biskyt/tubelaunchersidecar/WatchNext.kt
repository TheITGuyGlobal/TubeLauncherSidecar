package com.biskyt.tubelaunchersidecar

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.BaseColumns
import androidx.core.net.toUri
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.TvContractCompat.PreviewProgramColumns
import androidx.tvprovider.media.tv.TvContractCompat.WatchNextPrograms
import androidx.tvprovider.media.tv.WatchNextProgram
import com.biskyt.tubelaunchersidecar.core.Card
import com.biskyt.tubelaunchersidecar.core.StoredCard
import com.biskyt.tubelaunchersidecar.core.WatchNextPlan

/**
 * The app's cards in Android's Watch Next table. A launcher reads that table whenever it likes, so it never waits for
 * this app. Android gives an app only its own rows.
 */
class WatchNext(private val context: Context) {
    private val resolver = context.contentResolver

    /** The app's rows in the table. None on a device without the table. */
    fun stored(): List<StoredCard> = attempt {
        resolver.query(WatchNextPrograms.CONTENT_URI, columns, null, null, null)?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val card = Card(
                        id = c.getString(1).orEmpty(),
                        title = c.getString(2).orEmpty(),
                        subtitle = c.getString(3),
                        pictureUrl = c.getString(4).orEmpty(),
                        at = c.getLong(5),
                        durationMs = c.getLong(6),
                        positionMs = c.getLong(7)
                    )
                    add(StoredCard(c.getLong(0), card, removed = c.getInt(8) == 0))
                }
            }
        }
    }.orEmpty()

    /** Changes the table as [plan] says. */
    fun write(plan: WatchNextPlan) {
        attempt {
            plan.delete.forEach { resolver.delete(TvContractCompat.buildWatchNextProgramUri(it), null, null) }
            plan.update.forEach { (row, card) ->
                resolver.update(TvContractCompat.buildWatchNextProgramUri(row), card.values(), null, null)
            }
            plan.insert.forEach { resolver.insert(WatchNextPrograms.CONTENT_URI, it.values()) }
        }
    }

    /** Null on a device without the table, or that does not let the app use it. */
    private fun <T> attempt(work: () -> T): T? = try {
        work()
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: SecurityException) {
        null
    }

    // The builder's setters are public, but on a base class that is private to the library, which lint reports.
    @SuppressLint("RestrictedApi")
    private fun Card.values(): ContentValues = WatchNextProgram.Builder()
        .setType(PreviewProgramColumns.TYPE_CLIP)
        .setWatchNextType(if (positionMs > 0) WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE else WatchNextPrograms.WATCH_NEXT_TYPE_NEW)
        .setLastEngagementTimeUtcMillis(at)
        .setTitle(title)
        // Android's table has no column for a channel's name. Launchers show the episode's title under the title.
        .setEpisodeTitle(subtitle)
        .setPosterArtUri(pictureUrl.toUri())
        .setPosterArtAspectRatio(PreviewProgramColumns.ASPECT_RATIO_16_9)
        .setDurationMillis(durationMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        .setLastPlaybackPositionMillis(positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        .setIntentUri(PlayActivity.intent(context, id).toUri(Intent.URI_INTENT_SCHEME).toUri())
        .setInternalProviderId(id)
        .build()
        .toContentValues()

    private companion object {
        // These names are public, but on an interface that is private to the library.
        @SuppressLint("RestrictedApi")
        val columns = arrayOf(
            BaseColumns._ID,
            WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID,
            WatchNextPrograms.COLUMN_TITLE,
            WatchNextPrograms.COLUMN_EPISODE_TITLE,
            WatchNextPrograms.COLUMN_POSTER_ART_URI,
            WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
            WatchNextPrograms.COLUMN_DURATION_MILLIS,
            WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS,
            WatchNextPrograms.COLUMN_BROWSABLE
        )
    }
}
