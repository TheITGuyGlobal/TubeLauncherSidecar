package com.biskyt.tubelaunchersidecar.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackTrackerTest {
    private val tracker = PlaybackTracker()
    private fun media(id: String, length: Long = 600_000) = PlaybackTracker.Media(id, id, "Channel", length)

    @Test
    fun `the place goes on while the video plays, and stops with it`() {
        assertNull(tracker.media(media("a"), 0))
        tracker.position(100_000, 1f, 0)
        assertEquals(130_000L, tracker.current(30_000)?.positionMs)
        tracker.position(130_000, 0f, 30_000)
        assertEquals(130_000L, tracker.end(90_000)?.positionMs)
        assertNull(tracker.end(90_000))
    }

    @Test
    fun `the place never passes the end`() {
        tracker.media(media("a"), 0)
        tracker.position(590_000, 1f, 0)
        assertEquals(600_000L, tracker.end(3_600_000)?.positionMs)
    }

    @Test
    fun `the next video's start before its id does not lose the last video's place`() {
        tracker.media(media("a"), 0)
        tracker.position(300_000, 1f, 0)
        tracker.position(0, 0f, 10_000)
        assertEquals(310_000L, tracker.current(10_100)?.positionMs)
        val last = tracker.media(media("b"), 10_500)
        assertEquals("a" to 310_000L, last?.id to last?.positionMs)
        assertEquals("b" to 0L, tracker.current(10_600)?.let { it.id to it.positionMs })
    }

    @Test
    fun `the next video's id before its start does not take the last video's place`() {
        tracker.media(media("a"), 0)
        tracker.position(300_000, 1f, 0)
        assertEquals(301_000L, tracker.media(media("b"), 1_000)?.positionMs)
        assertNull(tracker.current(1_100))
    }

    @Test
    fun `a video that plays again from its start counts after a while`() {
        tracker.media(media("a"), 0)
        tracker.position(300_000, 1f, 0)
        tracker.position(0, 1f, 10_000)
        assertEquals(20_000L, tracker.current(30_000)?.positionMs)
    }

    @Test
    fun `the place does not go on after the player stops`() {
        tracker.media(media("a"), 0)
        tracker.position(100_000, 1f, 0)
        tracker.stop(10_000)
        assertEquals(110_000L, tracker.end(3_600_000)?.positionMs)
    }

    @Test
    fun `the next video does not take the place of one that played again from its start`() {
        tracker.media(media("a"), 0)
        tracker.position(300_000, 1f, 0)
        tracker.position(0, 1f, 10_000)
        assertEquals(300_000L, tracker.media(media("b"), 310_000)?.positionMs)
        assertNull(tracker.current(310_100))
    }

    @Test
    fun `a length that comes later stays`() {
        tracker.media(media("a", 0), 0)
        tracker.position(1_000, 0f, 0)
        tracker.media(media("a"), 1)
        tracker.media(media("a", 0), 2)
        assertEquals(600_000L, tracker.current(3)?.durationMs)
    }
}
