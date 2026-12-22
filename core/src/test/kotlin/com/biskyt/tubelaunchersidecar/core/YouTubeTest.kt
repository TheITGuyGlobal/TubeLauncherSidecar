package com.biskyt.tubelaunchersidecar.core

import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** The client and its readers, on made-up replies in the shapes that YouTube sends. */
class YouTubeTest {
    private val server = MockWebServer()
    private val replies = mutableMapOf<String, (RecordedRequest) -> MockResponse>()
    private val asked = mutableListOf<RecordedRequest>()
    private val channel = "UC" + "a".repeat(22)
    private val account = Account("refresh", ClientData("client", "secret"), "Me", "page-1")
    private lateinit var youTube: YouTube

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(asked) { asked += request }
                return replies[request.requestUrl!!.encodedPath]?.invoke(request) ?: MockResponse().setResponseCode(404)
            }
        }
        server.start()
        youTube = YouTube(OkHttpClient(), server.url("/").toString().trimEnd('/'))
    }

    @After
    fun tearDown() = server.shutdown()

    private fun reply(path: String, body: String, code: Int = 200) {
        replies[path] = { MockResponse().setResponseCode(code).setBody(body) }
    }

    private fun tile(id: String, percent: Int?, style: String = "DEFAULT") = """{"tileRenderer":{
        "header":{"tileHeaderRenderer":{"thumbnailOverlays":[
          ${percent?.let { """{"thumbnailOverlayResumePlaybackRenderer":{"percentDurationWatched":$it}},""" }.orEmpty()}
          {"thumbnailOverlayTimeStatusRenderer":{"text":{"simpleText":"1:02:03"},"style":"$style"}}]}},
        "metadata":{"tileMetadataRenderer":{"title":{"simpleText":"Title $id"},
          "lines":[{"lineRenderer":{"items":[{"lineItemRenderer":{"text":{"runs":[{"text":"Garden "},{"text":"Talk"}]}}}]}}]}},
        "menu":{"items":[{"navigationEndpoint":{"browseEndpoint":{"browseId":"$channel"}}}]},
        "onSelectCommand":{"watchEndpoint":{"videoId":"$id"}}}}"""

    private val history = """{"contents":[${tile("aaaaaaaaaaa", 40)},${tile("bbbbbbbbbbb", null)},${tile("ccccccccccc", 5, "LIVE")},
        {"tileRenderer":{"contentType":"SOMETHING_NEW"}}]}"""

    @Test
    fun `the history gives each video's length, channel and percentage`() {
        val items = Parsers.history(Json.parseToJsonElement(history))
        assertEquals(HistoryItem("aaaaaaaaaaa", "Title aaaaaaaaaaa", channel, "Garden Talk", 3_723_000, 40), items[0])
        assertEquals(listOf("aaaaaaaaaaa" to 40, "bbbbbbbbbbb" to 0), items.map { it.id to it.percent })
    }

    @Test
    fun `the subscriptions page gives the channels inside its tabs`() {
        // The channel's id is inside a base64 message, as YouTube sends it.
        val inside = byteArrayOf(0x8a.toByte(), 3, 26, 10, 24) + channel.toByteArray()
        val params = java.util.Base64.getUrlEncoder().encodeToString(inside).replace("=", "%3D")
        val page = """{"tabs":[
            {"tabRenderer":{"title":"All","endpoint":{"browseEndpoint":{"browseId":"FEsubscriptions"}}}},
            {"tabRenderer":{"title":"Garden Talk","endpoint":{"browseEndpoint":{"browseId":"FEsubscriptions","params":"$params"}}}},
            {"tabRenderer":{"title":"Broken","endpoint":{"browseEndpoint":{"params":"*"}}}}]}"""
        assertEquals(listOf(Subscription(channel, "Garden Talk")), Parsers.subscriptions(Json.parseToJsonElement(page)))
    }

    @Test
    fun `a feed gives its videos without Shorts`() = runBlocking {
        fun entry(id: String, link: String) = "<entry><yt:videoId>$id</yt:videoId><title>A &amp; B</title>" +
            "<link rel=\"alternate\" href=\"https://www.youtube.com/$link\"/><published>2026-12-01T10:00:00+00:00</published></entry>"
        reply(
            "/feeds/videos.xml",
            "<feed xmlns:yt=\"http://www.youtube.com/xml/schemas/2015\" xmlns=\"http://www.w3.org/2005/Atom\">" +
                entry("aaaaaaaaaaa", "watch?v=aaaaaaaaaaa") + entry("bbbbbbbbbbb", "shorts/bbbbbbbbbbb") + "</feed>"
        )
        assertEquals(listOf(FeedEntry("aaaaaaaaaaa", "A & B", 1_796_119_200_000)), youTube.feed(channel))
        assertEquals("UULF" + "a".repeat(22), asked.single().requestUrl?.queryParameter("playlist_id"))
    }

    @Test
    fun `sign-in reads the client from YouTube's page, and waits for the user`() = runBlocking {
        reply("/tv", """<script id="base-js" src="/s/base.js"></script>""")
        reply("/s/base.js", """x={clientId:"123-abc.apps.googleusercontent.com",y:"s3cret"}""")
        reply(
            "/o/oauth2/device/code",
            """{"user_code":"AB-CD","device_code":"dev","interval":5,"expires_in":60,"verification_url":"https://u"}"""
        )
        val code = youTube.startSignIn()
        assertEquals(ClientData("123-abc.apps.googleusercontent.com", "s3cret"), code.client)
        reply(
            "/tv",
            "<script>var s = document.createElement('script');if (x) {s.src = y('');} else {s.src = '/s/base.js';}s.id = 'base-js';</script>"
        )
        assertEquals(code.client, youTube.startSignIn().client)
        assertEquals(
            listOf("AB-CD", "https://u", "5000", "60000"),
            listOf(code.userCode, code.url, "${code.intervalMs}", "${code.expiresInMs}")
        )
        reply("/o/oauth2/token", """{"error":"authorization_pending"}""", 428)
        assertEquals(SignInResult.Waiting, youTube.checkSignIn(code))
        reply("/o/oauth2/token", """{"error":"access_denied"}""", 400)
        assertTrue(youTube.checkSignIn(code) is SignInResult.Failed)
        reply("/o/oauth2/token", """{"access_token":"a","refresh_token":"r"}""")
        assertEquals(SignInResult.Done("r"), youTube.checkSignIn(code))
    }

    @Test
    fun `one access token serves many requests, and a refused one is renewed once`() = runBlocking {
        var given = 0
        replies["/o/oauth2/token"] = { MockResponse().setBody("""{"access_token":"t${++given}","expires_in":3600}""") }
        reply("/youtubei/v1/browse", history)
        youTube.history(account)
        assertEquals(2, youTube.history(account).size)
        assertEquals(1, given)
        assertEquals("page-1", asked.last().getHeader("X-Goog-Pageid"))
        replies["/youtubei/v1/browse"] = {
            if (it.getHeader("Authorization") == "Bearer t2") MockResponse().setBody(history) else MockResponse().setResponseCode(401)
        }
        assertEquals(2, youTube.history(account).size)
        assertEquals(2, given)
    }

    @Test
    fun `a sign-in that YouTube ended is told apart from a failure`() = runBlocking {
        reply("/o/oauth2/token", """{"error":"invalid_grant"}""", 400)
        assertTrue(failure { youTube.history(account) } is SignedOutException)
        reply("/o/oauth2/token", "", 503)
        assertTrue(failure { youTube.history(account) } !is SignedOutException)
    }

    @Test
    fun `the accounts have their names and page ids`() {
        val list = """{"contents":[{"accountItem":{"accountName":{"simpleText":"Me"},"isSelected":true}},
            {"accountItem":{"accountName":{"runs":[{"text":"Brand"}]},"serviceEndpoint":{"x":[{"pageIdToken":{"pageId":"77"}}]}}},
            {"accountItem":{"accountName":{"simpleText":"Off"},"isDisabled":true}}]}"""
        val expected = listOf(YouTubeAccount("Me", null, true), YouTubeAccount("Brand", "77", false))
        assertEquals(expected, Parsers.accounts(Json.parseToJsonElement(list)))
    }

    @Test
    fun `a picture that is not there, and no answer`() = runBlocking {
        reply("/yes.jpg", "")
        assertEquals(true, youTube.exists(server.url("/yes.jpg").toString()))
        assertEquals(false, youTube.exists(server.url("/no.jpg").toString()))
        reply("/broken.jpg", "", 500)
        assertNull(youTube.exists(server.url("/broken.jpg").toString()))
    }

    private suspend fun failure(work: suspend () -> Unit): IOException {
        try {
            work()
        } catch (e: IOException) {
            return e
        }
        fail("No failure")
        error("")
    }
}
