package com.biskyt.tubelaunchersidecar

import com.biskyt.tubelaunchersidecar.core.SavedState
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** The app's one file, in its private storage. It is read once, at the first use. */
class Store(private val file: File) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }
    private val lock = Mutex()
    private val current = MutableStateFlow<SavedState?>(null)

    /** The state as the app has it now; null until the first use. */
    val state: StateFlow<SavedState?> = current.asStateFlow()

    suspend fun get(): SavedState = current.value ?: lock.withLock { load() }

    /** Changes the state, and saves it if [change] made a difference. One change at a time. */
    suspend fun update(change: (SavedState) -> SavedState): SavedState = lock.withLock {
        val before = load()
        val after = change(before)
        if (after != before) {
            withContext(Dispatchers.IO) { save(after) }
            current.value = after
        }
        after
    }

    private suspend fun load(): SavedState = current.value ?: withContext(Dispatchers.IO) { read() }.also { current.value = it }

    private fun read(): SavedState = try {
        if (file.exists()) json.decodeFromString(file.readText()) else SavedState()
    } catch (_: IllegalArgumentException) {
        // Broken: kept beside the new one, for a look.
        file.renameTo(File(file.path + ".bad"))
        SavedState()
    } catch (_: IOException) {
        SavedState()
    }

    /** Written to a second file first, so that a TV that loses power keeps the old state or gets the new one. */
    private fun save(state: SavedState) {
        val next = File(file.path + ".new")
        try {
            next.outputStream().use {
                it.write(json.encodeToString(state).toByteArray())
                it.fd.sync()
            }
            Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: IOException) {
            // The storage is full: the state stays in memory, and the next change tries again.
            next.delete()
        }
    }
}
