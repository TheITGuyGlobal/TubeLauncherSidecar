package com.biskyt.tubelaunchersidecar.core

import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What a new install needs to go on: the settings, the sign-in and the chosen channels. The videos are not in it: they
 * come back from YouTube's history. [format] says which version of this class wrote it.
 */
@Serializable
data class Backup(
    val app: String,
    val format: Int,
    val madeAt: Long,
    val settings: Settings,
    val account: Account,
    val subscriptions: List<Subscription>,
    val followed: Set<String>
) {
    fun toJson(): String = json.encodeToString(this)

    /**
     * Whether an automatic backup can take the place of the [latest] one: only if it holds something else. One with no
     * channels does not replace one with channels: a new sign-in has none yet, and a restore must bring them back.
     */
    fun replaces(latest: Backup?): Boolean =
        latest == null || (this != latest.copy(madeAt = madeAt) && (followed.isNotEmpty() || latest.followed.isEmpty()))

    companion object {
        private const val APP = "TubeLauncherSidecar"
        private const val FORMAT = 1
        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            encodeDefaults = true
        }

        /** Null while nobody is signed in: an empty backup must never take the place of a good one. */
        fun of(state: SavedState, now: Long): Backup? = state.account?.let {
            Backup(APP, FORMAT, now, state.settings, it, state.subscriptions, state.followed)
        }

        /** Reads [text], or says why it cannot. */
        fun parse(text: String): Backup {
            val backup = try {
                json.decodeFromString<Backup>(text)
            } catch (_: IllegalArgumentException) {
                null
            }
            if (backup?.app != APP) throw IOException("This file is not a backup of Tube Launcher Sidecar")
            if (backup.format > FORMAT) throw IOException("A newer version of the app made this backup")
            return backup
        }
    }
}
