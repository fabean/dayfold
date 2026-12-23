package com.bluedroplabs.dayfold

import okhttp3.mockwebserver.*
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class DayfoldTest {
    private val server = MockWebServer()
    private val routes = ConcurrentHashMap<String, (JSONObject) -> MockResponse>()
    private val calls = CopyOnWriteArrayList<List<String>>()
    private val base get() = server.url("/api").toString()
    private val api get() = Immich(base, "token", false)

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                calls.add(listOf(request.method.orEmpty(), request.path.orEmpty(),
                    request.getHeader("Authorization").orEmpty(), request.getHeader("x-api-key").orEmpty(), body))
                val route = routes[request.path] ?: return MockResponse().setResponseCode(404)
                return route(JSONObject(body.ifEmpty { "{}" }))
            }
        }
        server.start()
    }
    @After fun stop() = server.shutdown()

    private fun respond(path: String, status: Int = 200, reply: (JSONObject) -> String) {
        routes["/api$path"] = {
            MockResponse().setResponseCode(status).setBody(reply(it)).apply {
                if (status == 302) addHeader("Location", "$base/redirected")
            }
        }
    }

    @Test fun normalizesServerAddresses() {
        assertEquals("https://photos.example/api", serverUrl("photos.example/api/", false))
        assertEquals("https://photos.example/path/api", serverUrl("https://photos.example/path/", false))
        assertEquals("http://192.168.1.3:2283/api", serverUrl("http://192.168.1.3:2283", true))
        for (url in listOf("http://public.example", "http://172.32.0.1", "https://test@photos.example",
            "https://photos.example?token=x", "http://10.1.1.2.example")) {
            assertThrows(Problem::class.java) { serverUrl(url, true) }
        }
        assertThrows(Problem::class.java) { serverUrl("http://10.0.0.2", false) }
    }

    @Test fun signsInAndUsesCorrectHeaders() {
        respond("/auth/login", 201) { """{"accessToken":"token"}""" }
        respond("/albums") { """[{"id":"abc","albumName":"Mountains","assetCount":2}]""" }
        assertEquals("token", Immich.login(base, "test@example.com", "sample"))
        assertEquals("Mountains", api.albums().single().name)
        Immich(base, "key", true).albums()
        assertEquals("POST", calls[0][0])
        assertEquals("sample", JSONObject(calls[0].last()).getString("password"))
        assertEquals(listOf("Bearer token", ""), calls[1].subList(2, 4))
        assertEquals(listOf("", "key"), calls[2].subList(2, 4))
    }

    @Test fun refusesRedirects() {
        respond("/albums", 302) { "{}" }
        respond("/redirected") { "[]" }
        assertThrows(Problem::class.java) { api.albums() }
        assertEquals(1, calls.size)
    }

    @Test fun embeddedPhotosExcludeHiddenTrashedAndVideo() {
        respond("/albums/abc") { """{"albumName":"Trips","assets":[
            {"type":"VIDEO","id":"movie"}, {"type":"IMAGE","id":"still"},
            {"type":"IMAGE","id":"trash","isTrashed":true},
            {"type":"IMAGE","id":"secret","visibility":"locked"},
            {"type":"IMAGE","id":"hidden","visibility":"hidden"}]}""" }
        assertEquals(listOf(Photo("still", "")), api.photos("abc").second)
        assertEquals(1, calls.size)
    }

    @Test fun modernAlbumSearchUsesCursorAndDeduplicates() {
        respond("/albums/abc") { """{"albumName":"Trips"}""" }
        respond("/server/version") { """{"major":4,"minor":0}""" }
        respond("/search/metadata") {
            if (it.optString("cursor") == "more") """{"assets":{"items":[{"type":"IMAGE","id":"one"},
                {"type":"IMAGE","id":"two"}],"nextCursor":null,"nextPage":null}}"""
            else """{"assets":{"items":[{"type":"IMAGE","id":"one"}],"nextCursor":"more"}}"""
        }
        assertEquals(listOf("one", "two"), api.photos("abc").second.map { it.id })
        calls.drop(2).forEach {
            assertEquals("abc", JSONObject(it.last()).getJSONObject("filter")
                .getJSONObject("albumIds").getJSONArray("any").getString(0))
        }
    }

    @Test fun earlyVersionThreeUsesScopedPageNumbers() {
        respond("/albums/abc") { """{"albumName":"Trips"}""" }
        respond("/server/version") { """{"major":3,"minor":0}""" }
        respond("/search/metadata") {
            if (it.optInt("page") == 2) """{"assets":{"items":[{"type":"IMAGE","id":"two"}]}}"""
            else """{"assets":{"items":[],"nextPage":"2"}}"""
        }
        assertEquals("two", api.photos("abc").second.single().id)
        calls.drop(2).forEach { assertEquals("abc", JSONObject(it.last()).getJSONArray("albumIds").getString(0)) }
    }

    @Test fun handlesEmptySingleWrapAndElapsedIntervals() {
        assertEquals(0, nextIndex(0, 0, false))
        assertEquals(0, nextIndex(0, 1, true))
        assertEquals(0, nextIndex(4, 5, false))
        assertEquals(2, nextIndex(4, 5, false, 8))
        repeat(100) { assertTrue(nextIndex(1, 3, true) in listOf(0, 2)) }
    }
}
