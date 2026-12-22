package com.biskyt.tubelaunchersidecar

import android.os.Bundle
import androidx.core.os.bundleOf
import com.biskyt.tubelaunchersidecar.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SavedStateTest {
    @Test
    fun `the app restores only what the same version saved`() {
        val saved = Bundle()
        Robolectric.buildActivity(MainActivity::class.java).use { first ->
            first.create().get().savedStateRegistry.registerSavedStateProvider("panel") { bundleOf("open" to "yes") }
            first.saveInstanceState(saved)
        }
        assertEquals("yes", restored(saved))
        // Version 0.2.1 and earlier did not say which version saved it.
        saved.remove(MainActivity.SAVED_BY)
        assertEquals(null, restored(saved))
    }

    private fun restored(saved: Bundle): String? = Robolectric.buildActivity(MainActivity::class.java).use {
        it.create(Bundle(saved)).get().savedStateRegistry.consumeRestoredStateForKey("panel")?.getString("open")
    }
}
