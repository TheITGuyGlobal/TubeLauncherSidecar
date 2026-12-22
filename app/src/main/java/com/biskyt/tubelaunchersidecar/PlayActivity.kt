package com.biskyt.tubelaunchersidecar

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.net.toUri
import com.biskyt.tubelaunchersidecar.core.isVideoId
import kotlinx.coroutines.runBlocking

/** What a card opens: it sends the card's video to SmartTube, and shows nothing itself. */
class PlayActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.data?.lastPathSegment
        // One small file at most, and no network. An activity with no display must finish before it returns.
        if (id.isVideoId()) SmartTube.open(this, runBlocking { sidecar.store.get() }, SmartTube.video(id!!))
        finish()
    }

    companion object {
        fun intent(context: Context, id: String): Intent =
            Intent(Intent.ACTION_VIEW, "sidecar://video/$id".toUri(), context, PlayActivity::class.java)
    }
}
