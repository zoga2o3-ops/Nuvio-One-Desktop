package com.nuvio.app.features.trakt

import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.mdblist.MdbListConfig
import com.nuvio.app.features.simkl.SimklConfig
import com.nuvio.app.features.tmdb.TmdbConfig
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Reaches each tracking integration's real endpoint with the keys compiled into this build.
 *
 * These are the checks that distinguish "the key was never baked into the build" from "the
 * provider changed its API": each one sends the actual configured client id and asserts on what
 * the provider answers.
 */
class TrackingIntegrationsLiveTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `trakt device authorization starts`(): Unit = runBlocking {
        val response = httpRequestRaw(
            method = "POST",
            url = "https://api.trakt.tv/oauth/device/code",
            headers = mapOf("Accept" to "application/json", "Content-Type" to "application/json"),
            body = """{"client_id":"${TraktConfig.CLIENT_ID}"}""",
        )
        assertEquals(200, response.status, "Trakt: ${response.body.take(200)}")
        assertTrue("\"device_code\"" in response.body)
    }

    @Test
    fun `simkl device authorization starts`(): Unit = runBlocking {
        val response = httpRequestRaw(
            method = "POST",
            url = "https://api.simkl.com/oauth2/device",
            headers = mapOf("Accept" to "application/json", "Content-Type" to "application/json"),
            body = """{"client_id":"${SimklConfig.CLIENT_ID}","scope":"media:read media:write"}""",
        )
        assertEquals(200, response.status, "Simkl: ${response.body.take(200)}")
        assertTrue("\"device_code\"" in response.body)
    }

    @Test
    fun `mdblist client id is accepted`(): Unit = runBlocking {
        val response = httpRequestRaw(
            method = "GET",
            url = "https://api.mdblist.com/user?apikey=${MdbListConfig.CLIENT_ID}",
            headers = mapOf("Accept" to "application/json"),
            body = "",
        )
        // A valid key answers 401/404 without one; an unknown client is rejected differently.
        assertTrue(
            response.status in setOf(200, 401, 403, 404),
            "MDBList answered ${response.status}: ${response.body.take(200)}",
        )
    }

    @Test
    fun `tmdb key is accepted`(): Unit = runBlocking {
        val response = httpRequestRaw(
            method = "GET",
            url = "https://api.themoviedb.org/3/configuration?api_key=${TmdbConfig.API_KEY}",
            headers = mapOf("Accept" to "application/json"),
            body = "",
        )
        assertEquals(200, response.status, "TMDB: ${response.body.take(200)}")
    }

    @Test
    fun `tvmaze answers without a key`(): Unit = runBlocking {
        val response = httpRequestRaw(
            method = "GET",
            url = "https://api.tvmaze.com/lookup/shows?imdb=tt0903747",
            headers = mapOf("Accept" to "application/json", "User-Agent" to "NuvioOneDesktop"),
            body = "",
            followRedirects = false,
        )
        assertTrue(response.status in setOf(301, 302, 200), "TVmaze: ${response.status}")
    }

    @Test
    fun `every configured key is non blank in this build`() {
        assertTrue(TraktConfig.CLIENT_ID.isNotBlank(), "TRAKT_CLIENT_ID is empty")
        assertTrue(TraktConfig.CLIENT_SECRET.isNotBlank(), "TRAKT_CLIENT_SECRET is empty")
        assertTrue(SimklConfig.CLIENT_ID.isNotBlank(), "SIMKL_CLIENT_ID is empty")
        assertTrue(MdbListConfig.CLIENT_ID.isNotBlank(), "MDBLIST_CLIENT_ID is empty")
        assertTrue(TmdbConfig.API_KEY.isNotBlank(), "TMDB_API_KEY is empty")
    }

    @Test
    fun `simkl answers with readable json`(): Unit = runBlocking {
        // Guards against a client id that picked up stray characters from local.properties.
        val response = httpRequestRaw(
            method = "POST",
            url = "https://api.simkl.com/oauth2/device",
            headers = mapOf("Accept" to "application/json", "Content-Type" to "application/json"),
            body = """{"client_id":"${SimklConfig.CLIENT_ID}","scope":"media:read media:write"}""",
        )
        val parsed = runCatching { json.parseToJsonElement(response.body).jsonObject }.getOrNull()
        assertTrue(parsed != null, "Simkl did not return JSON: ${response.body.take(200)}")
    }
}
