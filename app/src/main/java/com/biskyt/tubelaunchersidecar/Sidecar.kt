package com.biskyt.tubelaunchersidecar

import android.net.Uri
import androidx.annotation.MainThread
import androidx.annotation.VisibleForTesting
import com.biskyt.tubelaunchersidecar.core.Account
import com.biskyt.tubelaunchersidecar.core.Backup
import com.biskyt.tubelaunchersidecar.core.ClientData
import com.biskyt.tubelaunchersidecar.core.FeedEntry
import com.biskyt.tubelaunchersidecar.core.Library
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
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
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
    private val backups: BackupFiles,
    private val afterCloseMs: Long = 10_000,
    private val settleMs: Long = 1_000,
    private val now: () -> Long = System::currentTimeMillis
) {
    /** Made at its first use: a card must open without it. */
    val youTube by youTubeSource

    /** Work that must end even when the screen that started it closes. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Ends the background work, and waits until it stopped: a test's late write must not reach the next test. */
    @VisibleForTesting
    suspend fun stop() = scope.coroutineContext.job.cancelAndJoin()

    private val refreshLock = Mutex()
    private val publishLock = Mutex()
    private val busy = MutableStateFlow(false)

    val refreshing: StateFlow<Boolean> = busy.asStateFlow()

    /** Does [change] in the background, and shows it in Continue watching. */
    fun change(change: (SavedState, Long) -> SavedState): Job = scope.launch {
        update { change(it, now()) }
        backUpIfChanged()
    }

    private var settled: Job? = null

    /** Saves the change now. A held key makes many: the cards and the backup follow once, a moment after the last one. */
    @MainThread
    fun settings(change: (Settings) -> Settings): Job {
        val saved = scope.launch { store.update { it.copy(settings = change(it.settings)) } }
        settled?.cancel()
        return scope.launch {
            saved.join()
            delay(settleMs)
            publish()
            backUpIfChanged()
        }.also { settled = it }
    }

    @Volatile
    private var afterClose: Job? = null

    /** SmartTube's player closed. It tells YouTube the last place then, so the app asks for the history a moment later. */
    fun playerClosed() {
        afterClose?.cancel()
        afterClose = scope.launch {
            delay(afterCloseMs)
            some(::readHistory)
        }
    }

    fun startRefresh(force: Boolean): Job = scope.launch { refresh(force) }

    /** Asks only for the new videos of [channels]. */
    fun startFeeds(channels: Set<String>): Job = scope.launch { some { readFeeds(channels) } }

    /** Only [part] of a refresh, and its cards. */
    private suspend fun some(part: suspend () -> Unit) = working {
        if (store.get().account != null) ask(part) { it }
    }

    /** Runs [parts]; one that fails does not stop the others. Then shows the cards, with [change] made to the state too. */
    private suspend fun ask(vararg parts: suspend () -> Unit, change: (SavedState) -> SavedState) {
        val errors = parts.mapNotNull { attempt(it) }
        attempt(::findPictures)
        store.update { change(it).copy(lastError = errors.firstOrNull()) }
        // Also with no change: a new video can be too old now.
        publish()
        backUpIfChanged()
    }

    /** Makes a backup now. Fails with an IOException that says why. */
    suspend fun backUp() = backups.save(Backup.of(store.get(), now()) ?: throw IOException("Sign in first"))

    suspend fun latestBackup(): Backup? = backups.latest()

    suspend fun readBackup(file: Uri): Backup = backups.read(file)

    fun restore(backup: Backup): Job = scope.launch {
        update { Library.restore(it, backup) }
        refresh(force = true)
    }

    private suspend fun backUpIfChanged() {
        val state = store.get()
        val backup = Backup.of(state, now()) ?: return
        if (!state.settings.autoBackup || !backup.replaces(backups.latest())) return
        attempt { backups.save(backup) }?.let { problem -> store.update { it.copy(lastError = problem) } }
    }

    /** In the app's own scope: the sign-in screen goes as soon as the account is there. */
    fun signIn(refreshToken: String, client: ClientData, account: YouTubeAccount?): Job = scope.launch {
        update { Library.signIn(it, Account(refreshToken, client, account?.name, account?.pageId)) }
        refresh(force = true)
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
        val state = store.get()
        if (state.account == null) return@working publish()
        val since = now() - state.refreshedAt
        if (!force && since in 0 until REFRESH_GAP_MS) return@working
        ask(::readHistory, { readSubscriptions(force) }, { readFeeds() }) { Library.prune(it, now()).copy(refreshedAt = now()) }
    }

    /** Runs [part]; gives why it failed, or null. */
    private suspend fun attempt(part: suspend () -> Unit): String? = try {
        part()
        null
    } catch (e: SignedOutException) {
        // The followed channels stay for the next sign-in.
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
