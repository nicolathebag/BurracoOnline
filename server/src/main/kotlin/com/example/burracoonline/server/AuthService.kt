package com.example.burracoonline.server

import com.example.burracoonline.shared.protocol.AuthProvider
import com.example.burracoonline.shared.protocol.AuthProvidersStatus
import com.example.burracoonline.shared.protocol.BurracoJson
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class AuthConfig(
    val publicBaseUrl: String?,
    val sessionSecret: String,
    val googleClientId: String?,
    val googleClientSecret: String?,
    val facebookAppId: String?,
    val facebookAppSecret: String?
) {
    val isGoogleEnabled: Boolean get() = !googleClientId.isNullOrBlank() && !googleClientSecret.isNullOrBlank()
    val isFacebookEnabled: Boolean get() = !facebookAppId.isNullOrBlank() && !facebookAppSecret.isNullOrBlank()

    fun providersStatus(): AuthProvidersStatus = AuthProvidersStatus(
        google = isGoogleEnabled,
        facebook = isFacebookEnabled
    )

    companion object {
        fun fromEnv(): AuthConfig {
            val envSecret = System.getenv("SESSION_SECRET")?.takeIf { it.isNotBlank() }
            return AuthConfig(
                publicBaseUrl = System.getenv("PUBLIC_BASE_URL")?.trim()?.trimEnd('/')?.takeIf { it.isNotBlank() },
                sessionSecret = envSecret ?: UUID.randomUUID().toString() + UUID.randomUUID().toString(),
                googleClientId = System.getenv("GOOGLE_CLIENT_ID")?.trim()?.takeIf { it.isNotBlank() },
                googleClientSecret = System.getenv("GOOGLE_CLIENT_SECRET")?.trim()?.takeIf { it.isNotBlank() },
                facebookAppId = System.getenv("FACEBOOK_APP_ID")?.trim()?.takeIf { it.isNotBlank() },
                facebookAppSecret = System.getenv("FACEBOOK_APP_SECRET")?.trim()?.takeIf { it.isNotBlank() }
            )
        }
    }
}

data class OAuthUserInfo(
    val provider: AuthProvider,
    val providerUserId: String,
    val name: String,
    val email: String?,
    val avatarUrl: String?
)

data class PendingOAuthState(
    val provider: AuthProvider,
    val guestPlayerId: String?,
    val createdAtMs: Long = System.currentTimeMillis()
)

class AuthService(
    val config: AuthConfig,
    private val httpClient: HttpClient = HttpClient(CIO)
) {
    companion object {
        const val SESSION_COOKIE_NAME = "burraco_session"
        private const val STATE_TTL_MS = 10 * 60 * 1000L
        private const val PBKDF2_ITERATIONS = 120_000
        private const val PBKDF2_KEY_BITS = 256
    }

    private val secureRandom = SecureRandom()

    fun hashPassword(password: String): String {
        val salt = ByteArray(16)
        secureRandom.nextBytes(salt)
        val derived = pbkdf2(password, salt, PBKDF2_ITERATIONS, PBKDF2_KEY_BITS)
        val enc = Base64.getEncoder()
        return "pbkdf2_sha256\$$PBKDF2_ITERATIONS\$${enc.encodeToString(salt)}\$${enc.encodeToString(derived)}"
    }

    fun verifyPassword(password: String, storedHash: String): Boolean {
        val parts = storedHash.split('$')
        if (parts.size != 4 || parts[0] != "pbkdf2_sha256") return false
        val iterations = parts[1].toIntOrNull() ?: return false
        val salt = runCatching { Base64.getDecoder().decode(parts[2]) }.getOrNull() ?: return false
        val expected = runCatching { Base64.getDecoder().decode(parts[3]) }.getOrNull() ?: return false
        val actual = pbkdf2(password, salt, iterations, expected.size * 8)
        return MessageDigest.isEqual(actual, expected)
    }

    private fun pbkdf2(password: String, salt: ByteArray, iterations: Int, keyBits: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, keyBits)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private val pendingStates = ConcurrentHashMap<String, PendingOAuthState>()

    fun signSessionCookie(playerId: String): String {
        val payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(playerId.toByteArray(StandardCharsets.UTF_8))
        val sig = hmacSha256(payload)
        return "$payload.$sig"
    }

    fun verifySessionCookie(cookieValue: String?): String? {
        if (cookieValue.isNullOrBlank()) return null
        val dot = cookieValue.indexOf('.')
        if (dot <= 0 || dot == cookieValue.lastIndex) return null
        val payload = cookieValue.substring(0, dot)
        val sig = cookieValue.substring(dot + 1)
        val expected = hmacSha256(payload)
        if (!MessageDigest.isEqual(
                sig.toByteArray(StandardCharsets.UTF_8),
                expected.toByteArray(StandardCharsets.UTF_8)
            )
        ) {
            return null
        }
        return runCatching {
            String(Base64.getUrlDecoder().decode(payload), StandardCharsets.UTF_8)
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    fun createOAuthState(provider: AuthProvider, guestPlayerId: String?): String {
        val now = System.currentTimeMillis()
        pendingStates.entries.removeIf { now - it.value.createdAtMs > STATE_TTL_MS }
        val state = UUID.randomUUID().toString()
        pendingStates[state] = PendingOAuthState(provider, guestPlayerId?.takeIf { it.isNotBlank() }, now)
        return state
    }

    fun consumeOAuthState(state: String?, expectedProvider: AuthProvider): PendingOAuthState? {
        if (state.isNullOrBlank()) return null
        val entry = pendingStates.remove(state) ?: return null
        if (entry.provider != expectedProvider) return null
        if (System.currentTimeMillis() - entry.createdAtMs > STATE_TTL_MS) return null
        return entry
    }

    fun buildGoogleAuthUrl(baseUrl: String, state: String): String {
        val clientId = requireNotNull(config.googleClientId)
        val redirectUri = "$baseUrl/auth/google/callback"
        return "https://accounts.google.com/o/oauth2/v2/auth" +
            "?client_id=${enc(clientId)}" +
            "&redirect_uri=${enc(redirectUri)}" +
            "&response_type=code" +
            "&scope=${enc("openid email profile")}" +
            "&state=${enc(state)}" +
            "&prompt=select_account"
    }

    suspend fun completeGoogleCallback(code: String, baseUrl: String): OAuthUserInfo {
        val clientId = requireNotNull(config.googleClientId)
        val clientSecret = requireNotNull(config.googleClientSecret)
        val redirectUri = "$baseUrl/auth/google/callback"

        val tokenResp = httpClient.submitForm(
            url = "https://oauth2.googleapis.com/token",
            formParameters = parameters {
                append("code", code)
                append("client_id", clientId)
                append("client_secret", clientSecret)
                append("redirect_uri", redirectUri)
                append("grant_type", "authorization_code")
            }
        )
        if (!tokenResp.status.isSuccess()) {
            error("Errore scambio token Google (${tokenResp.status.value})")
        }
        val tokenJson = BurracoJson.parseToJsonElement(tokenResp.bodyAsText()).jsonObject
        val accessToken = tokenJson["access_token"]?.jsonPrimitive?.content
            ?: error("Access token Google mancante")

        val userResp = httpClient.get("https://www.googleapis.com/oauth2/v3/userinfo") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
        }
        if (!userResp.status.isSuccess()) {
            error("Errore recupero profilo Google (${userResp.status.value})")
        }
        val userJson = BurracoJson.parseToJsonElement(userResp.bodyAsText()).jsonObject
        val sub = userJson["sub"]?.jsonPrimitive?.content ?: error("ID utente Google mancante")
        val name = userJson["name"]?.jsonPrimitive?.content?.trim()?.take(18).orEmpty().ifEmpty { "Giocatore" }
        val email = userJson["email"]?.jsonPrimitive?.content
        val picture = userJson["picture"]?.jsonPrimitive?.content
        return OAuthUserInfo(AuthProvider.GOOGLE, sub, name, email, picture)
    }

    fun buildFacebookAuthUrl(baseUrl: String, state: String): String {
        val appId = requireNotNull(config.facebookAppId)
        val redirectUri = "$baseUrl/auth/facebook/callback"
        return "https://www.facebook.com/v21.0/dialog/oauth" +
            "?client_id=${enc(appId)}" +
            "&redirect_uri=${enc(redirectUri)}" +
            "&response_type=code" +
            "&scope=${enc("public_profile,email")}" +
            "&state=${enc(state)}"
    }

    suspend fun completeFacebookCallback(code: String, baseUrl: String): OAuthUserInfo {
        val appId = requireNotNull(config.facebookAppId)
        val appSecret = requireNotNull(config.facebookAppSecret)
        val redirectUri = "$baseUrl/auth/facebook/callback"

        val tokenResp = httpClient.get("https://graph.facebook.com/v21.0/oauth/access_token") {
            parameter("client_id", appId)
            parameter("client_secret", appSecret)
            parameter("redirect_uri", redirectUri)
            parameter("code", code)
        }
        if (!tokenResp.status.isSuccess()) {
            error("Errore scambio token Facebook (${tokenResp.status.value})")
        }
        val tokenJson = BurracoJson.parseToJsonElement(tokenResp.bodyAsText()).jsonObject
        val accessToken = tokenJson["access_token"]?.jsonPrimitive?.content
            ?: error("Access token Facebook mancante")

        val userResp = httpClient.get("https://graph.facebook.com/me") {
            parameter("fields", "id,name,email,picture.type(large)")
            parameter("access_token", accessToken)
        }
        if (!userResp.status.isSuccess()) {
            error("Errore recupero profilo Facebook (${userResp.status.value})")
        }
        val userJson = BurracoJson.parseToJsonElement(userResp.bodyAsText()).jsonObject
        val id = userJson["id"]?.jsonPrimitive?.content ?: error("ID utente Facebook mancante")
        val name = userJson["name"]?.jsonPrimitive?.content?.trim()?.take(18).orEmpty().ifEmpty { "Giocatore" }
        val email = userJson["email"]?.jsonPrimitive?.content
        val picture = userJson["picture"]?.jsonObject?.get("data")?.jsonObject?.get("url")?.jsonPrimitive?.content
        return OAuthUserInfo(AuthProvider.FACEBOOK, id, name, email, picture)
    }

    private fun hmacSha256(data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(config.sessionSecret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
        val bytes = mac.doFinal(data.toByteArray(StandardCharsets.UTF_8))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)
}
