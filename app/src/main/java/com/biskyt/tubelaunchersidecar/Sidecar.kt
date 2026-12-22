package com.biskyt.tubelaunchersidecar

import com.biskyt.tubelaunchersidecar.core.Account
import com.biskyt.tubelaunchersidecar.core.ClientData
import com.biskyt.tubelaunchersidecar.core.FeedEntry
import com.biskyt.tubelaunchersidecar.core.Library
import com.biskyt.tubelaunchersidecar.core.Playback
import com.biskyt.tubelaunchersidecar.core.SavedState
import com.biskyt.tubelaunchersidecar.core.Settings
import com.biskyt.tubelaunchersidecar.core.SignedOutException
import com.biskyt.tubelaunchersidecar.core.YouTube
import com.biskyt.tubelaunchersidecar.core.YouTubeAccount
import com.biskyt.tubelaunchersidecar.core.pictureUrl
import com.biskyt.tubelaunchersidecar.core.plan
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** The app's work. Every change goes to [store], then to Android's Watch Next table. */
class Sidecar(
    val store: Store,
    youTubeSource: Lazy<YouTube>,
    private val watchNext: WatchNext,
    private val now: () -> Long = System::currentTimeMillis
) {
    /** Made at its first use: a card must open without it. */
    val youTube by youTubeSource

    /** Work that must end even when the screen that started it closes. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val refreshLock = Mutex()
    private val publishLock = Mutex()
    private val busy = MutableStateFlow(false)

    val refreshing: StateFlow<Boolean> = busy.asStateFlow()

    /** Does [change] in the background, and shows it in Continue watching. */
    fun change(change: (SavedState, Long) -> SavedState): Job = scope.launch { update { change(it, now()) } }

    fun settings(change: (Settings) -> Settings): Job = change { s, _ -> s.copy(settings = change(s.settings)) }

    fun played(playback: Playback): Job = change { s, at -> Library.played(s, playback, at) }

    fun startRefresh(force: Boolean): Job = scope.launch { refresh(force) }

    /** Asks only for the new videos of [channels]. */
    fun startFeeds(channels: Set<String>): Job = scope.launch {
        working {
            val error = attempt { readFeeds(channels) }
            attempt(::findPictures)
            store.update { it.copy(lastError = error) }
            publish()
        }
    }

    suspend fun signIn(refreshToken: String, client: ClientData, account: YouTubeAccount?) {
        update { Library.signIn(it, Account(refreshToken, client, account?.name, account?.pageId)) }
        startRefresh(force = true)
    }

    private suspend fun update(change: (SavedState) -> SavedState) {
        val before = store.get()
        if (store.update(change) != before) publish()
    }

    /** Always the newest state, so that two writes in a row cannot end with the older cards. */
    private suspend fun publish() = publishLock.withLock {
        withContext(Dispatchers.IO) {
            val stored = watchNext.stored()
            val state = store.update { Library.removedInLauncher(it, stored) }
            watchNext.write(plan(stored, Library.cards(state, now())))
        }
    }

    /** One job for YouTube at a time. */
    private suspend fun working(work: suspend () -> Unit) = refreshLock.withLock {
        busy.value = true
        try {
            work()
        } finally {
            busy.value = false
        }
    }

    /**
     * Asks YouTube for the history, the subscriptions (once a day) and the followed channels' new videos. A part that
     * fails does not stop the others. Without [force], it does nothing soon after the last time.
     */
    suspend fun refresh(force: Boolean = false) = working {
        val since = now() - store.get().refreshedAt
        if (!force && since in 0 until REFRESH_GAP_MS) return@working
        val errors = listOfNotNull(attempt(::readHistory), attempt { readSubscriptions(force) }, attempt { readFeeds() })
        attempt(::findPictures)
        store.update { Library.prune(it, now()).copy(refreshedAt = now(), lastError = errors.firstOrNull()) }
        // Also with no change: a new video can be too old now.
        publish()
    }

    /** Runs [part]; gives why it failed, or null. */
    private suspend fun attempt(part: suspend () -> Unit): String? = try {
        part()
        null
    } catch (e: SignedOutException) {
        // The followed channels stay: their feeds need no sign-in.
        update { it.copy(account = null) }
        e.message
    } catch (e: IOException) {
        e.message ?: "No connection to YouTube"
    }

    private suspend fun readHistory() {
        val account = store.get().account ?: return
        val items = youTube.history(account)
        update { if (it.account == account) Library.history(it, items, now()) else it }
    }

    private suspend fun readSubscriptions(force: Boolean) {
        val state = store.get()
        val account = state.account ?: return
        if (!force && now() - state.subscriptionsAt in 0 until SUBSCRIPTIONS_GAP_MS) return
        val channels = youTube.subscriptions(account)
        // An empty reply is more often a change at YouTube than an account with no subscriptions.
        if (channels.isNotEmpty()) {
            update { if (it.account == account) it.copy(subscriptions = channels, subscriptionsAt = now()) else it }
        }
    }

    /** The new videos of the followed channels, or only of [channels]. */
    private suspend fun readFeeds(channels: Set<String>? = null) {
        val state = store.get()
        val errors = ConcurrentLinkedQueue<String>()
        val feeds = state.subscriptions.filter { it.id in state.followed && it.id in (channels ?: state.followed) }.together { channel ->
            var entries = emptyList<FeedEntry>()
            attempt { entries = youTube.feed(channel.id) }?.let(errors::add)
            channel to entries
        }
        store.update { feeds.fold(it) { s, (channel, entries) -> Library.feed(s, channel, entries, now()) } }
        errors.firstOrNull()?.let { throw IOException(it) }
    }

    /** Not every video has the large picture, and YouTube then sends a grey one: asked once for each card. */
    private suspend fun findPictures() {
        val state = store.get()
        val ids = Library.cards(state, now()).map { it.id }.filter { state.videos[it]?.largePicture == null }
        val found = ids.together { it to youTube.exists(pictureUrl(it, large = true)) }
        store.update { found.fold(it) { s, (id, large) -> Library.picture(s, id, large) } }
    }

    /** Does [work] for a few of these at the same time. */
    private suspend fun <T, R> List<T>.together(work: suspend (T) -> R): List<R> = coroutineScope {
        val places = Semaphore(MOST_REQUESTS)
        map { async { places.withPermit { work(it) } } }.awaitAll()
    }

    private companion object {
        const val MOST_REQUESTS = 4
        val REFRESH_GAP_MS = TimeUnit.MINUTES.toMillis(4)
        val SUBSCRIPTIONS_GAP_MS = TimeUnit.DAYS.toMillis(1)
    }
}
