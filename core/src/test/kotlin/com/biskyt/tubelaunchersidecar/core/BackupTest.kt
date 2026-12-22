package com.biskyt.tubelaunchersidecar.core

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    private val channel = Subscription("UC" + "a".repeat(22), "Garden Talk")
    private val state = SavedState(
        settings = Settings(app = SmartTubeApp.STABLE, startDelayMinutes = 5),
        account = Account("r", ClientData("c", "s"), "Me", "page"),
        subscriptions = listOf(channel),
        followed = setOf(channel.id),
        history = mapOf("aaaaaaaaaaa" to 40),
        historyAt = 5
    )

    @Test
    fun `a backup brings back the settings, the account and the channels`() {
        val backup = Backup.parse(Backup.of(state, 7)!!.toJson())
        val restored = Library.restore(SavedState(), backup)
        assertEquals(state.copy(history = emptyMap(), historyAt = 0), restored)
    }

    @Test
    fun `only a backup that holds something new replaces the latest, and never one that loses the channels`() {
        val latest = Backup.of(state, 7)!!
        assertTrue(latest.replaces(null))
        assertFalse(latest.copy(madeAt = 9).replaces(latest))
        assertTrue(latest.copy(settings = Settings()).replaces(latest))
        assertFalse(latest.copy(followed = emptySet()).replaces(latest))
        assertTrue(latest.replaces(latest.copy(followed = emptySet())))
    }

    @Test
    fun `there is no backup with no account, and other files are refused`() {
        assertNull(Backup.of(state.copy(account = null), 7))
        val good = Backup.of(state, 7)!!
        listOf("{", "[]", """{"app":"Other"}""", good.copy(app = "Other").toJson(), good.copy(format = 2).toJson()).forEach {
            assertThrows(IOException::class.java) { Backup.parse(it) }
        }
    }
}
