package com.biskyt.tubelaunchersidecar

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.biskyt.tubelaunchersidecar.core.SavedState
import com.biskyt.tubelaunchersidecar.core.SmartTubeApp

/** Opens SmartTube through the links that it takes. */
object SmartTube {
    /**
     * A video's link. SmartTube goes on from its own saved position. A link with no time is needed for that, and with
     * [fromStart] the time is 1 second, because SmartTube ignores 0.
     */
    fun video(id: String, fromStart: Boolean = false) = "https://www.youtube.com/watch?v=$id${if (fromStart) "&t=1s" else ""}"

    fun channel(id: String) = "https://www.youtube.com/channel/$id"

    /** The installed package of [app]; null if it is not installed. */
    fun installed(context: Context, app: SmartTubeApp): String? = app.packages.firstOrNull {
        context.packageManager.getLaunchIntentForPackage(it) != null ||
            context.packageManager.getLeanbackLaunchIntentForPackage(it) != null
    }

    /** Opens [url] in the version chosen in Settings, or says why not. */
    fun open(context: Context, state: SavedState, url: String) {
        val app = state.settings.app
        val name = installed(context, app)
        if (name != null) {
            val intent = Intent(Intent.ACTION_VIEW, url.toUri()).setPackage(name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (state.settings.selectAccount) state.account?.name?.let { intent.putExtra(ACCOUNT_NAME, it) }
            try {
                context.startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                // As if it were not installed.
            }
        }
        context.say("${app.label} is not installed")
    }

    /** SmartTube changes to its account with this name before it opens a link. No such account: no change. */
    private const val ACCOUNT_NAME = "account_name"
}
