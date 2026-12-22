package com.biskyt.tubelaunchersidecar.core

import kotlinx.serialization.Serializable

/** The SmartTube version that opens videos. [packages] has the current package name first, then the name before 2026. */
@Serializable
enum class SmartTubeApp(val label: String, val packages: List<String>) {
    BETA("SmartTube beta", listOf("org.smarttube.beta", "com.liskovsoft.smarttubetv.beta")),
    STABLE("SmartTube", listOf("org.smarttube.stable", "com.teamsmart.videomanager.tv"));

    fun next(): SmartTubeApp = entries[(ordinal + 1) % entries.size]

    companion object {
        val allPackages: Set<String> = entries.flatMap { it.packages }.toSet()
    }
}

@Serializable
data class Settings(
    val app: SmartTubeApp = SmartTubeApp.BETA,
    /** The most part-watched videos in Continue watching. */
    val partWatched: Int = 10,
    /** How long a new video stays in Continue watching. */
    val newDays: Int = 7,
    /** The most new videos from one channel. */
    val newPerChannel: Int = 3,
    /** Whether SmartTube changes to the signed-in account when a card opens (its `account_name` extra). */
    val selectAccount: Boolean = false,
    /** How long after the TV starts the app first asks YouTube. */
    val startDelayMinutes: Int = 1,
    val autoBackup: Boolean = true
)

/** The YouTube account that the app is signed in to. [pageId] is set only for a brand account. */
@Serializable
data class Account(val refreshToken: String, val client: ClientData, val name: String? = null, val pageId: String? = null)

@Serializable
data class Subscription(val id: String, val name: String)

/**
 * What the app knows about one video. Times are in milliseconds since 1970, and 0 means never. [removedAt] is when the
 * user took it off Continue watching: it comes back only if it is watched again.
 */
@Serializable
data class Video(
    val id: String,
    val title: String,
    val channelId: String? = null,
    val channelName: String? = null,
    val durationMs: Long = 0,
    val positionMs: Long = 0,
    val watched: Boolean = false,
    val lastWatchedAt: Long = 0,
    val publishedAt: Long = 0,
    val removedAt: Long = 0,
    /** Whether YouTube has the large 16:9 picture. Null until the app asked. */
    val largePicture: Boolean? = null
)

/** Everything the app saves: one file. */
@Serializable
data class SavedState(
    val settings: Settings = Settings(),
    val account: Account? = null,
    val subscriptions: List<Subscription> = emptyList(),
    val subscriptionsAt: Long = 0,
    /** The channels whose videos go in Continue watching, both part-watched and new. */
    val followed: Set<String> = emptySet(),
    val videos: Map<String, Video> = emptyMap(),
    /** How much of each video YouTube's history gave at the last read, in percent: to find what changed. */
    val history: Map<String, Int> = emptyMap(),
    val historyAt: Long = 0,
    val refreshedAt: Long = 0,
    val lastError: String? = null
) {
    /**
     * The id of the channel that [video] is from, or null. YouTube's history gives some videos a channel name and no id:
     * then it is the subscription with that name, if only one has it.
     */
    fun channelIdOf(video: Video): String? =
        video.channelId ?: subscriptions.filter { it.name == video.channelName }.distinctBy { it.id }.singleOrNull()?.id
}

private val videoId = Regex("[A-Za-z0-9_-]+")
private val videoLink = Regex("(?:v=|v%3D|youtu\\.be/|/watch/|vnd\\.youtube:/*)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])")
private const val VIDEO_ID_LENGTH = 11

/** Whether [this] can be a YouTube video id: ids come from other apps too. */
fun String?.isVideoId(): Boolean = this != null && length == VIDEO_ID_LENGTH && videoId.matches(this)

/** The YouTube video's id in another app's link, or null. */
fun videoIn(link: String): String? = videoLink.find(link)?.groupValues?.get(1)
