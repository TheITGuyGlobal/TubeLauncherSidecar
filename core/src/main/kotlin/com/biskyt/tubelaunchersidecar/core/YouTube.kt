package com.biskyt.tubelaunchersidecar.core

import java.io.IOException
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xml.sax.SAXException

/** What YouTube's TV page signs in with. The app reads it from that page, as SmartTube does: it is not in this code. */
@Serializable
data class ClientData(val id: String, val secret: String)

/** One of the sign-in's accounts. [pageId] is set only for a brand account. */
data class YouTubeAccount(val name: String, val pageId: String?, val selected: Boolean)

/** A sign-in to finish on another device: the user types [userCode] at [url]. */
data class SignInCode(
    val userCode: String,
    val url: String,
    val deviceCode: String,
    val intervalMs: Long,
    val expiresInMs: Long,
    val client: ClientData
) {
    /** The page with the code filled in, for a phone's camera. */
    val qrUrl get() = "$url?user_code=$userCode"
}

sealed interface SignInResult {
    data object Waiting : SignInResult
    data object SlowDown : SignInResult

    /** No more to ask. */
    sealed interface End : SignInResult
    data class Done(val refreshToken: String) : End
    data class Failed(val reason: String) : End
}

/** YouTube refused a request or sent a reply the app cannot read. The message has no token or address. */
open class YouTubeException(message: String) : IOException(message)

/** The sign-in is no longer valid: the user must sign in again. */
class SignedOutException : YouTubeException("YouTube ended the sign-in. Sign in again.")

/** Requests to YouTube. The signed-in ones use the private API of YouTube's TV app, which can change without notice. */
class YouTube(
    private val http: OkHttpClient,
    private val base: String = "https://www.youtube.com",
    private val now: () -> Long = System::currentTimeMillis
) {
    private class Access(val refreshToken: String, val header: String, val until: Long)

    @Volatile
    private var access: Access? = null

    suspend fun startSignIn(): SignInCode {
        val client = clientData()
        val reply = post(
            "/o/oauth2/device/code",
            buildJsonObject {
                put("client_id", client.id)
                put("device_id", UUID.randomUUID().toString())
                put("model_name", "ytlr::")
                put("scope", SCOPE)
            }
        )
        return SignInCode(
            userCode = reply.string("user_code") ?: throw unreadable("sign-in code"),
            url = reply.string("verification_url") ?: "https://www.google.com/device",
            deviceCode = reply.string("device_code") ?: throw unreadable("sign-in code"),
            intervalMs = (reply.string("interval")?.toLongOrNull() ?: 5) * 1000,
            expiresInMs = (reply.string("expires_in")?.toLongOrNull() ?: 1800) * 1000,
            client = client
        )
    }

    /** Asks once whether the user finished [code]. */
    suspend fun checkSignIn(code: SignInCode): SignInResult {
        val reply = token(code.client) {
            put("code", code.deviceCode)
            put("grant_type", "http://oauth.net/grant_type/device/1.0")
        }
        reply.string("refresh_token")?.let { return SignInResult.Done(it) }
        return when (val error = reply.string("error")) {
            "authorization_pending" -> SignInResult.Waiting
            "slow_down" -> SignInResult.SlowDown
            "access_denied" -> SignInResult.Failed("The sign-in was refused.")
            "expired_token" -> SignInResult.Failed("The code is too old.")
            else -> SignInResult.Failed("YouTube did not accept the sign-in (${error ?: "no reason given"}).")
        }
    }

    suspend fun accounts(refreshToken: String, client: ClientData): List<YouTubeAccount> {
        val body = context {
            putJsonObject("accountReadMask") {
                put("returnOwner", true)
                put("returnBrandAccounts", true)
                put("returnPersonaAccounts", false)
            }
        }
        return Parsers.accounts(signedIn(Account(refreshToken, client), "/youtubei/v1/account/accounts_list", body))
    }

    suspend fun history(account: Account): List<HistoryItem> = Parsers.history(browse(account, "FEhistory"))

    suspend fun subscriptions(account: Account): List<Subscription> = Parsers.subscriptions(browse(account, "FEsubscriptions"))

    private suspend fun browse(account: Account, page: String) = signedIn(account, "/youtubei/v1/browse", context { put("browseId", page) })

    /**
     * The newest videos of [channelId], from YouTube's public feeds (no sign-in). The first feed has only normal
     * videos. A channel without it uses the second, which also has live streams.
     */
    suspend fun feed(channelId: String): List<FeedEntry> {
        val videos = get("$base/feeds/videos.xml?playlist_id=UULF${channelId.removePrefix("UC")}")
        val xml =
            videos ?: get("$base/feeds/videos.xml?channel_id=$channelId") ?: throw YouTubeException("YouTube has no feed for a channel")
        return try {
            Parsers.feed(xml)
        } catch (_: SAXException) {
            throw unreadable("channel feed")
        }
    }

    /** The address of the channel that made [videoId], from YouTube's public oEmbed service; null if it gives none. */
    suspend fun channelAddress(videoId: String): String? =
        get("$base/oembed?format=json&url=https://www.youtube.com/watch?v=$videoId")?.let { parse(it).string("author_url") }

    /** Whether [url] exists; null when the app cannot tell. */
    suspend fun exists(url: String): Boolean? = try {
        call(Request.Builder().url(url).head().build()) { code, _ -> if (code == NOT_FOUND) false else (code == OK).takeIf { it } }
    } catch (e: CancellationException) {
        throw e
    } catch (_: IOException) {
        null
    }

    private suspend fun clientData(): ClientData {
        val page = get("$base/tv") ?: throw unreadable("TV page")
        val script = scriptAddresses.firstNotNullOfOrNull { it.find(page) }?.groupValues?.get(1) ?: throw unreadable("TV page")
        val code = get(if (script.startsWith("/")) base + script else script) ?: throw unreadable("TV page")
        val (id, secret) = clientPattern.find(code)?.destructured ?: throw unreadable("TV page")
        return ClientData(id, secret)
    }

    private suspend fun signedIn(account: Account, path: String, body: JsonObject): JsonElement = try {
        post(path, body, header(account), account.pageId)
    } catch (_: Unauthorised) {
        // The access token ended early: one more try with a new one.
        access = null
        try {
            post(path, body, header(account), account.pageId)
        } catch (_: Unauthorised) {
            throw YouTubeException("YouTube refused the sign-in for this request")
        }
    }

    private suspend fun header(account: Account): String {
        access?.takeIf { it.refreshToken == account.refreshToken && it.until > now() }?.let { return it.header }
        val asked = now()
        val reply = token(account.client) {
            put("refresh_token", account.refreshToken)
            put("grant_type", "refresh_token")
        }
        val token = reply.string("access_token") ?: when (val error = reply.string("error")) {
            "invalid_grant", "invalid_client", "unauthorized_client" -> throw SignedOutException()
            else -> throw YouTubeException("YouTube did not renew the sign-in (${error ?: "no reason given"})")
        }
        val lifetime = (reply.string("expires_in")?.toLongOrNull() ?: 3600) * 1000
        return "Bearer $token".also { access = Access(account.refreshToken, it, asked + lifetime * 5 / 6) }
    }

    /** The token address answers a refusal with HTTP 400 and the reason, so every reply is read. */
    private suspend fun token(client: ClientData, fill: JsonObjectBuilder.() -> Unit): JsonElement {
        val body = buildJsonObject {
            put("client_id", client.id)
            put("client_secret", client.secret)
            fill()
        }
        return post("/o/oauth2/token", body, anyReply = true)
    }

    private fun context(fill: JsonObjectBuilder.() -> Unit) = buildJsonObject {
        putJsonObject("context") {
            putJsonObject("client") {
                put("clientName", "TVHTML5")
                put("clientVersion", TV_VERSION)
                put("hl", "en")
                putJsonObject("tvAppInfo") {
                    put("appQuality", "TV_APP_QUALITY_FULL_ANIMATION")
                    put("zylonLeftNav", true)
                }
            }
        }
        fill()
    }

    private class Unauthorised : IOException()

    private suspend fun post(
        path: String,
        body: JsonObject,
        authorisation: String? = null,
        pageId: String? = null,
        anyReply: Boolean = false
    ): JsonElement {
        val request = Request.Builder().url("$base$path?prettyPrint=false")
            .post(body.toString().toRequestBody(jsonType))
            .header("User-Agent", TV_AGENT)
            .header("Referer", "$base/tv")
            .apply {
                authorisation?.let { header("Authorization", it) }
                pageId?.let { header("X-Goog-Pageid", it) }
            }
            .build()
        return call(request) { code, text ->
            if (code == UNAUTHORISED && authorisation != null) throw Unauthorised()
            if (code != OK && !(anyReply && code < SERVER_ERROR)) throw YouTubeException("YouTube answered with HTTP $code")
            parse(text)
        }
    }

    private fun parse(text: String): JsonElement = try {
        Json.parseToJsonElement(text)
    } catch (_: IllegalArgumentException) {
        throw unreadable("reply")
    }

    /** The text at [url], or null if there is none (HTTP 404). */
    private suspend fun get(url: String): String? = call(Request.Builder().url(url).header("User-Agent", TV_AGENT).build()) { code, text ->
        when (code) {
            OK -> text
            NOT_FOUND -> null
            else -> throw YouTubeException("YouTube answered with HTTP $code")
        }
    }

    private suspend fun <T> call(request: Request, read: (Int, String) -> T): T = runInterruptible(Dispatchers.IO) {
        http.newCall(request).execute().use { read(it.code, it.body?.string().orEmpty()) }
    }

    private fun unreadable(what: String) = YouTubeException("The app cannot read YouTube's $what. It may need an update.")

    private companion object {
        const val OK = 200
        const val UNAUTHORISED = 401
        const val NOT_FOUND = 404
        const val SERVER_ERROR = 500
        const val SCOPE = "http://gdata.youtube.com https://www.googleapis.com/auth/youtube-paid-content"
        const val TV_VERSION = "7.20260901.15.00"
        const val TV_AGENT = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold (unlike Gecko), " +
            "Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)"
        val jsonType = "application/json".toMediaType()

        /** The page has its script as a tag, or makes it as it loads: which one depends on the User-Agent. */
        val scriptAddresses = listOf(
            Regex("id=\"base-js\" src=\"([^\"]+)\""),
            Regex("\\.src\\s*=\\s*'([^']+)';[^']{0,20}\\.id\\s*=\\s*'base-js'")
        )
        val clientPattern = Regex("clientId:\"([-\\w]+\\.apps\\.googleusercontent\\.com)\",\\s*[$\\w]+:\"(\\w+)\"")
    }
}
