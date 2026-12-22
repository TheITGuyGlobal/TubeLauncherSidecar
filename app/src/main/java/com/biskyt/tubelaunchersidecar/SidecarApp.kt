package com.biskyt.tubelaunchersidecar

import android.app.Application
import android.content.Context
import android.view.Window
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.work.Configuration
import com.biskyt.tubelaunchersidecar.core.YouTube
import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/** Nothing is read or started here: Android starts the app in the background as the TV starts, for its listener. */
open class SidecarApp :
    Application(),
    Configuration.Provider {
    val sidecar: Sidecar by lazy { Sidecar(Store(File(filesDir, "state.json")), lazy(::youTube), WatchNext(this), BackupFiles(this)) }

    override val workManagerConfiguration: Configuration get() = Configuration.Builder().build()

    protected open fun youTube() = YouTube(OkHttpClient.Builder().callTimeout(CALL_TIMEOUT_S, TimeUnit.SECONDS).build())

    private companion object {
        const val CALL_TIMEOUT_S = 30L
    }
}

val Context.sidecar: Sidecar get() = (applicationContext as SidecarApp).sidecar

/** Hides the bars at the edges of a touch screen. A swipe from the edge shows them for a moment. */
fun Window.hideSystemBars() = WindowCompat.getInsetsController(this, decorView).run {
    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    hide(WindowInsetsCompat.Type.systemBars())
}

fun Context.say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
