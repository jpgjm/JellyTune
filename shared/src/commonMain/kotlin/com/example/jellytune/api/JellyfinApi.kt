package com.example.jellytune.api

import com.example.jellytune.AppInfo
import com.example.jellytune.log.AppLog
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json

/** An HTTP error from the server (status code and the start of the body). */
class ApiException(val status: Int, message: String) : Exception(message)

/** Who is calling: sent in the Authorization header of every request. */
data class ClientIdentity(val deviceName: String, val deviceId: String, val version: String)

/**
 * The Jellyfin endpoints the app uses (checked against the Jellyfin 12.4 controllers). Only non-deprecated
 * endpoints: artists come from /Items (MusicArtist) and genres from /Genres with the music library as parentId.
 *
 * Authentication: `Authorization: MediaBrowser Client=…, Device=…, DeviceId=…, Version=…, Token=…`
 * (AuthorizationContext reads the Authorization header; the token is also accepted as the ApiKey query
 * parameter, which the stream and download URLs use because the players can't add headers).
 */
class JellyfinApi(
    private val http: HttpClient,
    private val identity: ClientIdentity,
) {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    fun authHeader(token: String?): String = buildString {
        append("MediaBrowser Client=\"").append(AppInfo.CLIENT).append('"')
        append(", Device=\"").append(identity.deviceName.replace("\"", "")).append('"')
        append(", DeviceId=\"").append(identity.deviceId).append('"')
        append(", Version=\"").append(identity.version).append('"')
        if (token != null) append(", Token=\"").append(token).append('"')
    }

    private fun HttpRequestBuilder.auth(token: String?) {
        header("Authorization", authHeader(token))
    }

    private suspend fun check(r: HttpResponse, what: String): String {
        val body = r.bodyAsText()
        if (!r.status.isSuccess()) {
            AppLog.w(TAG, "$what: HTTP ${r.status.value} ${body.take(200)}")
            throw ApiException(r.status.value, "$what failed (HTTP ${r.status.value})")
        }
        return body
    }

    /** GET /System/Info/Public (no sign-in needed): checks that a URL is a Jellyfin server. */
    suspend fun publicInfo(server: String): PublicSystemInfo {
        val r = http.get("$server/System/Info/Public") { auth(null) }
        return json.decodeFromString(check(r, "System/Info/Public"))
    }

    /** POST /Users/AuthenticateByName */
    suspend fun authenticateByName(server: String, user: String, password: String): AuthenticationResult {
        val r = http.post("$server/Users/AuthenticateByName") {
            auth(null)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(AuthenticateUserByName.serializer(), AuthenticateUserByName(user, password)))
        }
        return json.decodeFromString(check(r, "Users/AuthenticateByName"))
    }

    /** GET /QuickConnect/Enabled */
    suspend fun quickConnectEnabled(server: String): Boolean {
        val r = http.get("$server/QuickConnect/Enabled") { auth(null) }
        return check(r, "QuickConnect/Enabled").trim() == "true"
    }

    /** POST /QuickConnect/Initiate → the code to show and the secret to poll with. */
    suspend fun quickConnectInitiate(server: String): QuickConnectResult {
        val r = http.post("$server/QuickConnect/Initiate") { auth(null) }
        return json.decodeFromString(check(r, "QuickConnect/Initiate"))
    }

    /** GET /QuickConnect/Connect?secret=… */
    suspend fun quickConnectState(server: String, secret: String): QuickConnectResult {
        val r = http.get("$server/QuickConnect/Connect") { auth(null); parameter("secret", secret) }
        return json.decodeFromString(check(r, "QuickConnect/Connect"))
    }

    /** POST /Users/AuthenticateWithQuickConnect */
    suspend fun authenticateWithQuickConnect(server: String, secret: String): AuthenticationResult {
        val r = http.post("$server/Users/AuthenticateWithQuickConnect") {
            auth(null)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(QuickConnectDto.serializer(), QuickConnectDto(secret)))
        }
        return json.decodeFromString(check(r, "Users/AuthenticateWithQuickConnect"))
    }

    /** GET /UserViews (the user's libraries). */
    suspend fun userViews(server: String, token: String, userId: String): BaseItemDtoQueryResult {
        val r = http.get("$server/UserViews") { auth(token); parameter("userId", userId) }
        return json.decodeFromString(check(r, "UserViews"))
    }

    /** GET /Items with the given query parameters. */
    suspend fun items(server: String, token: String, query: Map<String, String>): BaseItemDtoQueryResult {
        val r = http.get("$server/Items") {
            auth(token)
            query.forEach { (k, v) -> parameter(k, v) }
        }
        return json.decodeFromString(check(r, "Items"))
    }

    /** GET /Items/{itemId}?userId=… */
    suspend fun item(server: String, token: String, userId: String, itemId: String): BaseItemDto {
        val r = http.get("$server/Items/${itemId.encodeURLPathPart()}") {
            auth(token)
            parameter("userId", userId)
        }
        return json.decodeFromString(check(r, "Items/{id}"))
    }

    /** GET /Genres?parentId=<music library> (the music genres of that library). */
    suspend fun genres(server: String, token: String, query: Map<String, String>): BaseItemDtoQueryResult {
        val r = http.get("$server/Genres") {
            auth(token)
            query.forEach { (k, v) -> parameter(k, v) }
        }
        return json.decodeFromString(check(r, "Genres"))
    }

    /** GET /Audio/{itemId}/Lyrics. null when the track has none (HTTP 404). */
    suspend fun lyrics(server: String, token: String, itemId: String): LyricDto? {
        val r = http.get("$server/Audio/${itemId.encodeURLPathPart()}/Lyrics") { auth(token) }
        if (r.status == HttpStatusCode.NotFound) return null
        return json.decodeFromString(check(r, "Audio/{id}/Lyrics"))
    }

    /** POST /Sessions/Playing, /Sessions/Playing/Progress or /Sessions/Playing/Stopped. */
    suspend fun reportPlayback(server: String, token: String, kind: String, report: PlaybackReport) {
        val path = when (kind) {
            REPORT_START -> "Sessions/Playing"
            REPORT_PROGRESS -> "Sessions/Playing/Progress"
            else -> "Sessions/Playing/Stopped"
        }
        val r = http.post("$server/$path") {
            auth(token)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(PlaybackReport.serializer(), report))
        }
        check(r, path)
    }

    companion object {
        private const val TAG = "JellyfinApi"
        const val REPORT_START = "start"
        const val REPORT_PROGRESS = "progress"
        const val REPORT_STOPPED = "stopped"

        /** Removes spaces and the trailing slash, adds http:// when no scheme is given. */
        fun normalizeServerUrl(input: String): String {
            var s = input.trim().trimEnd('/')
            if (s.isEmpty()) return s
            if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "http://$s"
            return s
        }

        /**
         * GET /Items/{id}/Images/Primary (no sign-in needed) with no size or quality: the server sends the
         * original image file unchanged (Jellyfin ImageProcessor: default options return the original). Coil and
         * Media3 decode it down to the size they show. [tag] only makes the URL change when the image does.
         */
        fun primaryImageUrl(server: String, itemId: String, tag: String?): String =
            URLBuilder("$server/Items/${itemId.encodeURLPathPart()}/Images/Primary").apply {
                if (tag != null) parameters.append("tag", tag)
            }.buildString()

        /**
         * GET /Audio/{id}/universal: the server streams the original file when [containers] can play it, and
         * transcodes to MP3 otherwise or when the file is above [maxStreamingBitrate] (0 = no limit).
         */
        fun universalAudioUrl(
            server: String,
            token: String,
            userId: String,
            deviceId: String,
            itemId: String,
            containers: String,
            maxStreamingBitrate: Int,
        ): String = URLBuilder("$server/Audio/${itemId.encodeURLPathPart()}/universal").apply {
            parameters.append("userId", userId)
            parameters.append("deviceId", deviceId)
            parameters.append("container", containers)
            parameters.append("transcodingContainer", "mp3")
            parameters.append("audioCodec", "mp3")
            parameters.append("transcodingProtocol", "http")
            parameters.append("maxStreamingBitrate", (if (maxStreamingBitrate > 0) maxStreamingBitrate else 140_000_000).toString())
            parameters.append("ApiKey", token)
        }.buildString()

        /** GET /Items/{id}/Download: the original file, unchanged (needs the user's download permission). */
        fun downloadUrl(server: String, token: String, itemId: String): String =
            URLBuilder("$server/Items/${itemId.encodeURLPathPart()}/Download").apply {
                parameters.append("ApiKey", token)
            }.buildString()
    }
}
