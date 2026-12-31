package com.riviango.wear.data

import com.riviango.gen2.RivianGraphQLQueries
import com.riviango.gen2.RoutedCommand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Production Rivian GraphQL HTTP client using a single shared [OkHttpClient].
 *
 * Security improvements over v1.0.0:
 * - Zero `HttpLoggingInterceptor.Level.BODY` (never logs credentials, OTPs, cookies, or HMACs).
 * - Strict HTTPS-only gateway endpoint (`RivianGraphQLQueries.GRAPHQL_GATEWAY_URL`).
 */
class RivianApiClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build(),
) {
    @Volatile
    var csrfToken: String? = null

    @Volatile
    var appSessionToken: String? = null

    @Volatile
    var userSessionToken: String? = null

    sealed interface LoginResult {
        data class Authenticated(val userSessionToken: String) : LoginResult
        data class MfaRequired(val otpToken: String) : LoginResult
        data class Failed(val message: String) : LoginResult
    }

    suspend fun createCsrfToken(): Boolean = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("operationName", "CreateCSRFToken")
            .put(
                "query",
                "mutation CreateCSRFToken { createCsrfToken { __typename csrfToken appSessionToken } }",
            )
            .put("variables", JSONObject())
        val resp = postGraphQl(body, includeCsrf = false)
        val data = resp.optJSONObject("data")?.optJSONObject("createCsrfToken") ?: return@withContext false
        csrfToken = data.optString("csrfToken").takeIf { it.isNotBlank() }
        appSessionToken = data.optString("appSessionToken").takeIf { it.isNotBlank() }
        csrfToken != null && appSessionToken != null
    }

    suspend fun login(email: String, password: String): LoginResult = withContext(Dispatchers.IO) {
        if (csrfToken == null && !createCsrfToken()) {
            return@withContext LoginResult.Failed("Unable to initialize Rivian session")
        }
        val query = """
            mutation Login(${'$'}email: String!, ${'$'}password: String!) {
              login(email: ${'$'}email, password: ${'$'}password) {
                __typename
                ... on MobileLoginResponse {
                  accessToken
                  refreshToken
                  userSessionToken
                }
                ... on MobileMFALoginResponse {
                  otpToken
                }
              }
            }
        """.trimIndent()
        val payload = JSONObject()
            .put("operationName", "Login")
            .put("query", query)
            .put("variables", JSONObject().put("email", email).put("password", password))

        val resp = postGraphQl(payload, includeCsrf = true)
        parseLoginResponse(resp, "login")
    }

    suspend fun loginWithOtp(email: String, otpCode: String, otpToken: String): LoginResult =
        withContext(Dispatchers.IO) {
            val query = """
                mutation LoginWithOTP(${'$'}email: String!, ${'$'}otpCode: String!, ${'$'}otpToken: String!) {
                  loginWithOTP(email: ${'$'}email, otpCode: ${'$'}otpCode, otpToken: ${'$'}otpToken) {
                    __typename
                    ... on MobileLoginResponse {
                      accessToken
                      refreshToken
                      userSessionToken
                    }
                  }
                }
            """.trimIndent()
            val payload = JSONObject()
                .put("operationName", "LoginWithOTP")
                .put("query", query)
                .put(
                    "variables",
                    JSONObject()
                        .put("email", email)
                        .put("otpCode", otpCode)
                        .put("otpToken", otpToken),
                )
            val resp = postGraphQl(payload, includeCsrf = true)
            parseLoginResponse(resp, "loginWithOTP")
        }

    suspend fun ensureAppSession() {
        if (csrfToken.isNullOrBlank() || appSessionToken.isNullOrBlank()) {
            createCsrfToken()
        }
    }

    suspend fun fetchUserAndVehicles(): JSONObject = withContext(Dispatchers.IO) {
        ensureAppSession()
        val payload = JSONObject()
            .put("operationName", "getUserInfo")
            .put("query", RivianGraphQLQueries.VEHICLES_AND_ENROLLMENTS_QUERY)
            .put("variables", JSONObject())
        postGraphQl(payload, includeCsrf = false)
    }

    suspend fun fetchVehicleState(vehicleId: String, minimal: Boolean = false): JSONObject =
        withContext(Dispatchers.IO) {
            ensureAppSession()
            val query = if (minimal) {
                RivianGraphQLQueries.MINIMAL_VEHICLE_STATE_QUERY
            } else {
                RivianGraphQLQueries.GET_VEHICLE_STATE_QUERY
            }
            val payload = JSONObject()
                .put("operationName", "GetVehicleState")
                .put("query", query)
                .put("variables", JSONObject().put("vehicleID", vehicleId))
            postGraphQl(payload, includeCsrf = false)
        }

    suspend fun enrollPhone(
        userId: String,
        vehicleId: String,
        deviceName: String,
        publicKeyHex: String,
    ): Boolean = withContext(Dispatchers.IO) {
        ensureAppSession()
        val attrs = JSONObject()
            .put("userId", userId)
            .put("vehicleId", vehicleId)
            .put("deviceType", "android")
            .put("deviceName", deviceName)
            .put("publicKey", publicKeyHex)
        val payload = JSONObject()
            .put("operationName", "EnrollPhone")
            .put("query", RivianGraphQLQueries.ENROLL_PHONE_MUTATION)
            .put("variables", JSONObject().put("attrs", attrs))
        val resp = postGraphQl(payload, includeCsrf = true)
        resp.optJSONObject("data")?.optJSONObject("enrollPhone")?.optBoolean("success", false) == true
    }

    /**
     * Dispatches a routed command via either Gen 2/R2 Parallax (`SendRemoteCommand`)
     * or Gen 1 legacy (`sendVehicleCommand`).
     */
    suspend fun sendRoutedCommand(routed: RoutedCommand): Result<String> = withContext(Dispatchers.IO) {
        if (routed !is RoutedCommand.Unsupported) {
            ensureAppSession()
        }
        when (routed) {
            is RoutedCommand.Unsupported -> Result.failure(IllegalStateException(routed.reason))
            is RoutedCommand.Parallax -> {
                val payload = JSONObject()
                    .put("operationName", "SendRemoteCommand")
                    .put("query", RivianGraphQLQueries.SEND_PARALLAX_COMMAND_MUTATION)
                    .put(
                        "variables",
                        JSONObject()
                            .put("vehicleId", routed.vehicleId)
                            .put("model", routed.rvm)
                            .put("parallaxPayloadB64", routed.parallaxPayloadB64),
                    )
                val resp = postGraphQl(payload, includeCsrf = true)
                val errMsg = firstGraphQlError(resp)
                if (errMsg != null) return@withContext Result.failure(IOException(errMsg))
                val ok = resp.optJSONObject("data")
                    ?.optJSONObject("sendParallaxPayload")
                    ?.optBoolean("success", false) == true
                if (ok) Result.success(routed.commandId)
                else Result.failure(IOException("Vehicle rejected Parallax command (${routed.rvm})"))
            }
            is RoutedCommand.Legacy -> {
                val attrs = JSONObject()
                    .put("command", routed.command)
                    .put("hmac", routed.hmacHex)
                    .put("timestamp", routed.timestampMs.toString())
                    .put("vasPhoneId", routed.phoneId)
                    .put("deviceId", routed.identityId)
                    .put("vehicleId", routed.vehicleId)
                if (routed.params.isNotEmpty()) {
                    val paramsJson = JSONObject()
                    routed.params.forEach { (k, v) -> paramsJson.put(k, v) }
                    attrs.put("params", paramsJson)
                }
                val payload = JSONObject()
                    .put("operationName", "sendVehicleCommand")
                    .put("query", RivianGraphQLQueries.SEND_VEHICLE_COMMAND_MUTATION)
                    .put("variables", JSONObject().put("attrs", attrs))
                val resp = postGraphQl(payload, includeCsrf = true)
                val errMsg = firstGraphQlError(resp)
                if (errMsg != null) return@withContext Result.failure(IOException(errMsg))
                val cmdId = resp.optJSONObject("data")
                    ?.optJSONObject("sendVehicleCommand")
                    ?.optString("id")
                    ?.takeIf { it.isNotBlank() }
                if (cmdId != null) Result.success(cmdId)
                else Result.failure(IOException("Vehicle rejected legacy command (${routed.command})"))
            }
        }
    }

    private fun parseLoginResponse(resp: JSONObject, field: String): LoginResult {
        val err = firstGraphQlError(resp)
        if (err != null) return LoginResult.Failed(err)
        val node = resp.optJSONObject("data")?.optJSONObject(field)
            ?: return LoginResult.Failed("Empty authentication response")
        val typeName = node.optString("__typename")
        return when (typeName) {
            "MobileMFALoginResponse" -> {
                val otpToken = node.optString("otpToken")
                if (otpToken.isNotBlank()) LoginResult.MfaRequired(otpToken)
                else LoginResult.Failed("MFA required but otpToken missing")
            }
            "MobileLoginResponse" -> {
                val token = node.optString("userSessionToken")
                if (token.isNotBlank()) {
                    userSessionToken = token
                    LoginResult.Authenticated(token)
                } else {
                    LoginResult.Failed("Missing userSessionToken")
                }
            }
            else -> LoginResult.Failed("Unexpected login response: $typeName")
        }
    }

    private fun postGraphQl(body: JSONObject, includeCsrf: Boolean): JSONObject {
        val reqBuilder = Request.Builder()
            .url(RivianGraphQLQueries.GRAPHQL_GATEWAY_URL)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .header("Apollographql-Client-Name", APOLLO_CLIENT_NAME)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))

        if (includeCsrf) {
            csrfToken?.let { reqBuilder.header("csrf-token", it) }
        }
        appSessionToken?.let { reqBuilder.header("a-sess", it) }
        userSessionToken?.let { reqBuilder.header("u-sess", it) }

        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (raw.isBlank()) {
                throw IOException("HTTP ${response.code} with empty response")
            }
            return JSONObject(raw)
        }
    }

    private fun firstGraphQlError(resp: JSONObject): String? {
        val errors: JSONArray = resp.optJSONArray("errors") ?: return null
        if (errors.length() == 0) return null
        return errors.optJSONObject(0)?.optString("message")?.takeIf { it.isNotBlank() }
            ?: "Rivian API error"
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val APOLLO_CLIENT_NAME = "com.rivian.ios.consumer-apollo-ios"
        private const val USER_AGENT = "RivianApp/707 CFNetwork/1237 Darwin/20.4.0"
    }
}
