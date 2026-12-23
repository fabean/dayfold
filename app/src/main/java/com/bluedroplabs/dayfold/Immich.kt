package com.bluedroplabs.dayfold

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

data class Album(val id: String, val name: String, val count: Int, val cover: String? = null)
data class Photo(val id: String, val version: String)
class Problem(message: String) : IOException(message)

fun serverUrl(raw: String, allowHttp: Boolean): String {
    val input = raw.trim()
    val url = (if ("://" in input) input else "https://$input").toHttpUrlOrNull()
        ?: throw Problem("Enter your Immich server address, including the port if needed.")
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null)
        throw Problem("Enter just the server address, without credentials or sharing links.")
    if (!url.isHttps) {
        val ip = url.host.split('.').mapNotNull { it.toIntOrNull() }
        val local = ip.size == 4 && ip.all { it in 0..255 } && ip.joinToString(".") == url.host &&
            (ip[0] == 10 || ip[0] == 127 || ip[0] == 192 && ip[1] == 168 ||
                ip[0] == 172 && ip[1] in 16..31)
        if (!local || !allowHttp) throw Problem("Use HTTPS or approve HTTP for a private IPv4 address.")
    }
    return url.toString().trimEnd('/').removeSuffix("/api") + "/api"
}

private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .callTimeout(60, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

private fun JSONObject.id() = getString("id").also {
    if (!it.matches(Regex("[A-Za-z0-9_-]{1,128}"))) throw Problem("Invalid Immich identifier.")
}

class Immich(val base: String, private val secret: String, val apiKey: Boolean) {
    companion object {
        fun login(base: String, email: String, password: String): String {
            val body = JSONObject().put("email", email.trim()).put("password", password)
            return JSONObject(Immich(base, "", false).json("/auth/login", body)).getString("accessToken")
        }
    }

    private fun request(path: String, body: JSONObject? = null): Request {
        val builder = Request.Builder().url(base + path)
        if (secret.isNotBlank()) {
            if (apiKey) builder.header("x-api-key", secret)
            else builder.header("Authorization", "Bearer $secret")
        }
        if (body != null) builder.post(body.toString().toRequestBody("application/json".toMediaType()))
        return builder.build()
    }

    private fun execute(req: Request) = http.newCall(req).execute().also {
        if (!it.isSuccessful) {
            it.close()
            throw Problem(when (it.code) {
                401 -> if (secret.isBlank()) "Sign-in failed. Check your email and password."
                       else "Immich rejected this session or API key. Sign in again."
                403 -> "Immich denied access. Check your album and API key permissions."
                404 -> if ("/assets/" in req.url.encodedPath) "A photo is unavailable. Check the album in Immich and retry."
                       else "Server or album not found. Check your server address and album."
                in 300..399 -> "Enter the final Immich address. Redirects are disabled."
                else -> "Immich returned HTTP ${it.code}. Try again."
            })
        }
    }

    private fun json(path: String, body: JSONObject? = null) =
        execute(request(path, body)).use { it.body!!.string() }

    fun logout() {
        if (!apiKey) execute(request("/auth/logout", JSONObject())).close()
    }

    fun albums(): List<Album> {
        val list = JSONArray(json("/albums"))
        return List(list.length()) {
            val obj = list.getJSONObject(it)
            Album(obj.id(), obj.getString("albumName"), obj.optInt("assetCount"),
                obj.optString("albumThumbnailAssetId").takeIf {
                    it != "null" && it.matches(Regex("[A-Za-z0-9_-]{1,128}"))
                })
        }.sortedBy { it.name.lowercase() }
    }

    fun photos(album: String): Pair<String, List<Photo>> {
        val detail = JSONObject(json("/albums/$album"))
        val found = linkedMapOf<String, Photo>()
        fun collect(items: JSONArray) {
            for (i in 0 until items.length()) {
                val asset = items.getJSONObject(i)
                if (asset.optString("type") != "IMAGE" || asset.optBoolean("isTrashed") ||
                    asset.optString("visibility") in listOf("locked", "hidden")) continue
                val id = asset.id()
                found[id] = Photo(id, asset.optString("updatedAt"))
            }
        }
        val embedded = detail.optJSONArray("assets")
        if (embedded != null) {
            collect(embedded)
        } else {
            // Current Immich returns only album metadata. Older servers embed the assets.
            // Immich 3.0 and 3.1 only understand top-level albumIds. Never send
            // them an unknown filter that could result in an unscoped search.
            val version = JSONObject(json("/server/version"))
            val major = version.getInt("major")
            val modern = major >= 4 || major == 3 && version.getInt("minor") >= 2
            val ids = JSONArray().put(album)
            val body = JSONObject().put("size", 250)
            if (modern) body.put("filter", JSONObject().put("albumIds", JSONObject().put("any", ids)))
            else body.put("albumIds", ids)
            val seen = mutableSetOf<String>()
            while (true) {
                val page = JSONObject(json("/search/metadata", body)).getJSONObject("assets")
                collect(page.getJSONArray("items"))
                val next = page.optString("nextCursor", "").takeUnless { it.isEmpty() || it == "null" }
                val number = page.optInt("nextPage", 0)
                val token = next ?: number.takeIf { it > 0 }?.toString() ?: break
                if (!seen.add(token)) throw Problem("Immich repeated a page. Try syncing again.")
                if (next != null) body.put("cursor", next) else body.put("page", number)
            }
        }
        return detail.getString("albumName") to found.values.toList()
    }

    fun thumbnail(id: String): ByteArray? =
        execute(request("/assets/$id/thumbnail?size=thumbnail")).use {
            val source = it.body!!.source()
            if (source.request(2L * 1024 * 1024)) null else source.readByteArray()
        }

    fun download(id: String, dest: File) {
        execute(request("/assets/$id/thumbnail?size=preview")).use { result ->
            result.body!!.byteStream().use { input ->
                dest.outputStream().use { out ->
                    val buffer = ByteArray(32768)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > 64L * 1024 * 1024) throw Problem("A preview exceeded 64 MB.")
                        out.write(buffer, 0, read)
                    }
                }
            }
        }
    }
}
