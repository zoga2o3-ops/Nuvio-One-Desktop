package com.nuvio.app.features.trakt

import com.nuvio.app.features.addons.httpRequestRaw
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Exercises the Trakt device-authorization request through the same transport the app uses.
 *
 * "Could not start Trakt device authorization" appears when the POST fails or its response is
 * unreadable, so this reproduces that exact call: it is the fastest way to tell a bad key from a
 * transport/model problem.
 */
class TraktDeviceAuthorizationLiveTest {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Serializable
    private data class Request(@SerialName("client_id") val clientId: String)

    @Serializable
    private data class Response(
        @SerialName("device_code") val deviceCode: String? = null,
        @SerialName("user_code") val userCode: String? = null,
        @SerialName("verification_url") val verificationUrl: String? = null,
        @SerialName("expires_in") val expiresIn: Int? = null,
        val interval: Int? = null,
    )

    @Test
    fun `the configured client id starts a device authorization`(): Unit = runBlocking {
        assertTrue(
            TraktConfig.CLIENT_ID.isNotBlank(),
            "TRAKT_CLIENT_ID is missing from local.properties, so the build has no key",
        )

        val body = json.encodeToString(Request(clientId = TraktConfig.CLIENT_ID))
        val response = httpRequestRaw(
            method = "POST",
            url = "https://api.trakt.tv/oauth/device/code",
            headers = mapOf(
                "Accept" to "application/json",
                "Content-Type" to "application/json",
            ),
            body = body,
        )

        assertEquals(
            200,
            response.status,
            "Trakt rejected the device-code request: ${response.body.take(200)}",
        )

        val parsed = json.decodeFromString<Response>(response.body)
        assertNotNull(parsed.deviceCode, "no device_code in ${response.body.take(200)}")
        assertNotNull(parsed.userCode, "no user_code in ${response.body.take(200)}")
    }
}
