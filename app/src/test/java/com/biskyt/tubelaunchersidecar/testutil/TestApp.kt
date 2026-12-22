package com.biskyt.tubelaunchersidecar.testutil

import com.biskyt.tubelaunchersidecar.SidecarApp
import com.biskyt.tubelaunchersidecar.core.YouTube
import okhttp3.OkHttpClient

/** The real app, with no way to YouTube: nothing listens on port 1. */
class TestApp : SidecarApp() {
    override fun youTube() = YouTube(OkHttpClient(), "http://127.0.0.1:1")
}
