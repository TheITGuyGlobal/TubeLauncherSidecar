package com.biskyt.tubelaunchersidecar

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.media.tv.TvContract.Channels
import android.media.tv.TvContract.PreviewPrograms
import android.media.tv.TvContract.WatchNextPrograms
import android.net.Uri
import android.provider.BaseColumns
import android.text.format.DateUtils
import com.biskyt.tubelaunchersidecar.core.SmartTubeApp
import com.biskyt.tubelaunchersidecar.core.videoIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A look at what the YouTube app and SmartTube give to the TV's home screen: their Continue watching cards and their
 * channel rows. It answers whether these can take the place of the sign-in (`docs/local-rows.md`). It changes nothing.
 */
class TvRows(private val context: Context) {
    /** One heading with the facts under it. */
    data class Part(val title: String, val lines: List<String>)

    val allowed: Boolean get() = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    suspend fun read(): List<Part> = withContext(Dispatchers.IO) {
        try {
            val cards = rows(WatchNextPrograms.CONTENT_URI).filter { wanted(it[WatchNextPrograms.COLUMN_PACKAGE_NAME]) }
            val channels = rows(Channels.CONTENT_URI).filter { wanted(it[Channels.COLUMN_PACKAGE_NAME]) }
            val programmes = rows(PreviewPrograms.CONTENT_URI).groupBy { it[PreviewPrograms.COLUMN_CHANNEL_ID] }
            continueWatching(cards) + channels.map { channel ->
                val items = programmes[channel[BaseColumns._ID]].orEmpty()
                    .sortedByDescending { it[PreviewPrograms.COLUMN_WEIGHT]?.toIntOrNull() ?: 0 }
                part("Row “${channel[Channels.COLUMN_DISPLAY_NAME]}” of ${channel[Channels.COLUMN_PACKAGE_NAME]}", items)
            }.ifEmpty { listOf(Part("Channel rows", listOf("None from YouTube or SmartTube"))) }
        } catch (e: SecurityException) {
            listOf(Part("The TV refused", listOf(e.message.orEmpty())))
        } catch (e: IllegalArgumentException) {
            listOf(Part("The TV has no such table", listOf(e.message.orEmpty())))
        }
    }

    private fun continueWatching(cards: List<Map<String, String?>>): List<Part> = cards
        .groupBy { it[WatchNextPrograms.COLUMN_PACKAGE_NAME] }
        .map { (app, items) ->
            part("Continue watching from $app", items.sortedByDescending { it[ENGAGED]?.toLongOrNull() ?: 0 })
        }
        .ifEmpty { listOf(Part("Continue watching", listOf("No cards from YouTube or SmartTube"))) }

    private fun part(title: String, items: List<Map<String, String?>>) =
        Part("$title: ${items.size}", items.take(SHOWN).map(::describe).ifEmpty { listOf("Empty") })

    /** The facts that matter: the subtitle can name the channel, and the link must hold the video's id. */
    private fun describe(item: Map<String, String?>): String {
        val position = item[WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS]?.toLongOrNull()
        val length = item[WatchNextPrograms.COLUMN_DURATION_MILLIS]?.toLongOrNull()?.let { DateUtils.formatElapsedTime(it / SECOND) }
        val link = item[WatchNextPrograms.COLUMN_INTENT_URI].orEmpty()
        return listOfNotNull(
            item[WatchNextPrograms.COLUMN_TITLE],
            item[WatchNextPrograms.COLUMN_EPISODE_TITLE]?.let { "episode title: $it" },
            item[WatchNextPrograms.COLUMN_SHORT_DESCRIPTION]?.let { "description: $it" },
            item[WatchNextPrograms.COLUMN_AUTHOR]?.let { "author: $it" },
            "place: ${position?.let { DateUtils.formatElapsedTime(it / SECOND) } ?: "none"} of ${length ?: "unknown"}",
            item[ENGAGED]?.toLongOrNull()?.let { "last watched: ${DateUtils.getRelativeTimeSpanString(it)}" },
            "video id: ${videoIn(link) ?: "none, link: ${link.take(LINK_SHOWN)}"}"
        ).joinToString("\n")
    }

    /** Every row, with every column. Android 9 refuses a selection from an app that is not part of the system. */
    private fun rows(uri: Uri): List<Map<String, String?>> = context.contentResolver.query(uri, null, null, null, null)?.use { c ->
        buildList { while (c.moveToNext()) add(c.row()) }
    }.orEmpty()

    private fun Cursor.row() = columnNames.withIndex()
        .filter { (i, _) -> getType(i) != Cursor.FIELD_TYPE_BLOB }.associate { (i, name) -> name to getString(i) }

    private fun wanted(app: String?) = app != null && (app in SmartTubeApp.allPackages || "youtube" in app)

    /** Asks SmartTube to write its rows again now. It does so itself each 15 minutes, but not while it is open. */
    fun askSmartTube(app: SmartTubeApp): Boolean {
        val name = SmartTube.installed(context, app) ?: return false
        context.sendBroadcast(Intent(UPDATE).setComponent(ComponentName(name, UPDATER)).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES))
        return true
    }

    companion object {
        const val PERMISSION = "android.permission.READ_TV_LISTINGS"
        private const val ENGAGED = WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS
        private const val UPDATER = "com.liskovsoft.leanbackassistant.channels.UpdateChannelsReceiver"

        /** One of the actions that SmartTube's receiver takes, and the only kind that Android lets another app send. */
        private const val UPDATE = "com.htc.intent.action.QUICKBOOT_POWERON"
        private const val SHOWN = 8
        private const val LINK_SHOWN = 120
        private const val SECOND = 1_000L
    }
}
