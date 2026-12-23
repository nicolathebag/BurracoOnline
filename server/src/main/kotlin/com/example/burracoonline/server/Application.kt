package com.example.burracoonline.server

import com.example.burracoonline.shared.protocol.AuthProvider
import com.example.burracoonline.shared.protocol.BurracoJson
import com.example.burracoonline.shared.protocol.ProfileResponse
import io.ktor.http.ContentType
import io.ktor.http.Cookie
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.http.content.staticResources
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.util.date.GMTDate
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlin.time.Duration.Companion.seconds

fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    val repo = createPlayerRepositoryFromEnv()
    val authService = AuthService(AuthConfig.fromEnv())
    val manager = GameServerManager(playerRepository = repo)
    embeddedServer(Netty, port = port, host = "0.0.0.0") {
        burracoModule(
            manager = manager,
            playerRepository = repo,
            authService = authService
        )
    }.start(wait = true)
}

private fun ApplicationCall.resolvePublicBaseUrl(authService: AuthService): String {
    authService.config.publicBaseUrl?.let { return it }
    val proto = request.headers["X-Forwarded-Proto"]?.substringBefore(',')?.trim()
        ?: request.local.scheme
    val host = request.headers["X-Forwarded-Host"]?.substringBefore(',')?.trim()
        ?: request.headers["Host"]?.trim()
        ?: "${request.local.serverHost}:${request.local.serverPort}"
    return "$proto://$host".trimEnd('/')
}

private fun ApplicationCall.isSecureRequest(): Boolean {
    val proto = request.headers["X-Forwarded-Proto"]?.substringBefore(',')?.trim()
        ?: request.local.scheme
    return proto.equals("https", ignoreCase = true)
}

private fun ApplicationCall.setSessionCookie(authService: AuthService, playerId: String) {
    response.cookies.append(
        Cookie(
            name = AuthService.SESSION_COOKIE_NAME,
            value = authService.signSessionCookie(playerId),
            path = "/",
            httpOnly = true,
            secure = isSecureRequest(),
            maxAge = 60 * 60 * 24 * 30,
            extensions = mapOf("SameSite" to "Lax")
        )
    )
}

private fun encQuery(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

@Serializable
private data class EmailRegisterRequest(
    val email: String,
    val password: String,
    val nickname: String = "",
    val guestPlayerId: String? = null
)

@Serializable
private data class EmailLoginRequest(
    val email: String,
    val password: String
)

fun Application.burracoModule(
    manager: GameServerManager? = null,
    playerRepository: PlayerRepository = FilePlayerRepository(null),
    authService: AuthService = AuthService(AuthConfig.fromEnv())
) {
    val gameManager = manager ?: GameServerManager(playerRepository = playerRepository)

    install(ContentNegotiation) {
        json()
    }
    install(WebSockets) {
        pingPeriod = 15.seconds
        timeout = 30.seconds
        maxFrameSize = Long.MAX_VALUE
        masking = false
    }

    routing {
        get("/api/info") {
            val payload = buildJsonObject {
                put("service", "Burraco Online Server")
                put("status", "ok")
                put("wsPath", "/ws")
                put("healthPath", "/health")
            }.toString()
            call.respondText(payload, ContentType.Application.Json, HttpStatusCode.OK)
        }

        get("/health") {
            val res = gameManager.resourcesSnapshot()
            val payload = buildJsonObject {
                put("status", "ok")
                put("rooms", res.activeTables)
                put("maxTables", res.maxTables)
                put("availableTables", res.availableTables)
                put("players", res.activePlayers)
                put("memoryUsagePercent", res.memoryUsagePercent)
                put("capacityLevel", res.level.name)
            }.toString()
            call.respondText(payload, ContentType.Application.Json, HttpStatusCode.OK)
        }

        get("/api/resources") {
            call.respondText(
                BurracoJson.encodeToString(gameManager.resourcesSnapshot()),
                ContentType.Application.Json,
                HttpStatusCode.OK
            )
        }

        get("/api/tables") {
            val payload = BurracoJson.encodeToString(gameManager.openTablesSnapshot())
            call.respondText(payload, ContentType.Application.Json, HttpStatusCode.OK)
        }

        get("/api/tables/{code}") {
            val code = call.parameters["code"].orEmpty()
            val preview = gameManager.tablePreview(code)
            if (preview == null) {
                val err = buildJsonObject {
                    put("error", "Tavolo non trovato o già iniziato")
                }.toString()
                call.respondText(err, ContentType.Application.Json, HttpStatusCode.NotFound)
            } else {
                call.respondText(BurracoJson.encodeToString(preview), ContentType.Application.Json, HttpStatusCode.OK)
            }
        }

        get("/api/leaderboard") {
            val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 100) ?: 50
            val board = playerRepository.getLeaderboard(limit)
            call.respondText(BurracoJson.encodeToString(board), ContentType.Application.Json, HttpStatusCode.OK)
        }

        get("/api/profile/{playerId}") {
            val playerId = call.parameters["playerId"].orEmpty()
            val profile = playerRepository.getProfile(playerId)
            if (profile == null) {
                val err = buildJsonObject { put("error", "Profilo non trovato") }.toString()
                call.respondText(err, ContentType.Application.Json, HttpStatusCode.NotFound)
                return@get
            }
            val recent = playerRepository.getRecentMatches(playerId, limit = 20)
            val payload = ProfileResponse(
                authenticated = profile.provider != AuthProvider.GUEST,
                profile = profile,
                recentMatches = recent,
                providers = authService.config.providersStatus()
            )
            call.respondText(BurracoJson.encodeToString(payload), ContentType.Application.Json, HttpStatusCode.OK)
        }

        get("/auth/providers") {
            call.respondText(
                BurracoJson.encodeToString(authService.config.providersStatus()),
                ContentType.Application.Json,
                HttpStatusCode.OK
            )
        }

        get("/auth/me") {
            val verifiedId = authService.verifySessionCookie(call.request.cookies[AuthService.SESSION_COOKIE_NAME])
            val guestId = call.request.queryParameters["guestId"]?.takeIf { it.isNotBlank() }
            val targetId = verifiedId ?: guestId
            val profile = targetId?.let { playerRepository.getProfile(it) }
            val recent = if (profile != null) playerRepository.getRecentMatches(profile.playerId, limit = 20) else emptyList()
            val payload = ProfileResponse(
                authenticated = verifiedId != null && profile != null && profile.provider != AuthProvider.GUEST,
                profile = profile,
                recentMatches = recent,
                providers = authService.config.providersStatus()
            )
            call.respondText(BurracoJson.encodeToString(payload), ContentType.Application.Json, HttpStatusCode.OK)
        }

        post("/auth/logout") {
            call.response.cookies.append(
                Cookie(
                    name = AuthService.SESSION_COOKIE_NAME,
                    value = "",
                    path = "/",
                    httpOnly = true,
                    secure = call.isSecureRequest(),
                    maxAge = 0,
                    expires = GMTDate.START,
                    extensions = mapOf("SameSite" to "Lax")
                )
            )
            call.respondText("""{"ok":true}""", ContentType.Application.Json, HttpStatusCode.OK)
        }

        post("/auth/register") {
            val req = runCatching {
                BurracoJson.decodeFromString<EmailRegisterRequest>(call.receiveText())
            }.getOrNull() ?: run {
                call.respondText("""{"error":"Dati non validi"}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                return@post
            }

            val email = req.email.trim().lowercase()
            if (!email.contains("@") || !email.contains(".") || email.length < 5) {
                call.respondText("""{"error":"Inserisci un indirizzo email valido"}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                return@post
            }
            if (req.password.length < 6) {
                call.respondText("""{"error":"La password deve avere almeno 6 caratteri"}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                return@post
            }

            val passwordHash = authService.hashPassword(req.password)
            val result = playerRepository.registerEmailAccount(
                email = email,
                nickname = req.nickname,
                passwordHash = passwordHash,
                linkGuestPlayerId = req.guestPlayerId?.takeIf { it.isNotBlank() }
            )
            result.fold(
                onSuccess = { profile ->
                    call.setSessionCookie(authService, profile.playerId)
                    val recent = playerRepository.getRecentMatches(profile.playerId, limit = 20)
                    val payload = ProfileResponse(
                        authenticated = true,
                        profile = profile,
                        recentMatches = recent,
                        providers = authService.config.providersStatus()
                    )
                    call.respondText(BurracoJson.encodeToString(payload), ContentType.Application.Json, HttpStatusCode.OK)
                },
                onFailure = { err ->
                    val json = buildJsonObject {
                        put("error", err.message ?: "Registrazione non riuscita")
                    }.toString()
                    call.respondText(json, ContentType.Application.Json, HttpStatusCode.Conflict)
                }
            )
        }

        post("/auth/login") {
            val req = runCatching {
                BurracoJson.decodeFromString<EmailLoginRequest>(call.receiveText())
            }.getOrNull() ?: run {
                call.respondText("""{"error":"Dati non validi"}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                return@post
            }

            val creds = playerRepository.findEmailCredentials(req.email)
            if (creds == null || !authService.verifyPassword(req.password, creds.second)) {
                call.respondText("""{"error":"Email o password non corretti"}""", ContentType.Application.Json, HttpStatusCode.Unauthorized)
                return@post
            }

            val profile = creds.first
            call.setSessionCookie(authService, profile.playerId)
            val recent = playerRepository.getRecentMatches(profile.playerId, limit = 20)
            val payload = ProfileResponse(
                authenticated = true,
                profile = profile,
                recentMatches = recent,
                providers = authService.config.providersStatus()
            )
            call.respondText(BurracoJson.encodeToString(payload), ContentType.Application.Json, HttpStatusCode.OK)
        }

        get("/auth/google") {
            if (!authService.config.isGoogleEnabled) {
                call.respondRedirect("/?auth_error=${encQuery("Login Google non ancora configurato sul server")}")
                return@get
            }
            val guestId = call.request.queryParameters["guestId"]
            val state = authService.createOAuthState(AuthProvider.GOOGLE, guestId)
            val baseUrl = call.resolvePublicBaseUrl(authService)
            call.respondRedirect(authService.buildGoogleAuthUrl(baseUrl, state))
        }

        get("/auth/google/callback") {
            val errorParam = call.request.queryParameters["error"]
            if (errorParam != null) {
                call.respondRedirect("/?auth_error=${encQuery("Accesso Google annullato")}")
                return@get
            }
            val code = call.request.queryParameters["code"]
            val state = call.request.queryParameters["state"]
            val pending = authService.consumeOAuthState(state, AuthProvider.GOOGLE)
            if (code.isNullOrBlank() || pending == null) {
                call.respondRedirect("/?auth_error=${encQuery("Sessione Google non valida o scaduta")}")
                return@get
            }
            try {
                val baseUrl = call.resolvePublicBaseUrl(authService)
                val info = authService.completeGoogleCallback(code, baseUrl)
                val profile = playerRepository.upsertOAuthProfile(
                    provider = info.provider,
                    providerUserId = info.providerUserId,
                    nickname = info.name,
                    email = info.email,
                    avatarUrl = info.avatarUrl,
                    linkGuestPlayerId = pending.guestPlayerId
                )
                call.setSessionCookie(authService, profile.playerId)
                call.respondRedirect("/?auth_ok=google")
            } catch (e: Exception) {
                call.respondRedirect("/?auth_error=${encQuery(e.message ?: "Errore login Google")}")
            }
        }

        get("/auth/facebook") {
            if (!authService.config.isFacebookEnabled) {
                call.respondRedirect("/?auth_error=${encQuery("Login Facebook non ancora configurato sul server")}")
                return@get
            }
            val guestId = call.request.queryParameters["guestId"]
            val state = authService.createOAuthState(AuthProvider.FACEBOOK, guestId)
            val baseUrl = call.resolvePublicBaseUrl(authService)
            call.respondRedirect(authService.buildFacebookAuthUrl(baseUrl, state))
        }

        get("/auth/facebook/callback") {
            val errorParam = call.request.queryParameters["error"]
            if (errorParam != null) {
                call.respondRedirect("/?auth_error=${encQuery("Accesso Facebook annullato")}")
                return@get
            }
            val code = call.request.queryParameters["code"]
            val state = call.request.queryParameters["state"]
            val pending = authService.consumeOAuthState(state, AuthProvider.FACEBOOK)
            if (code.isNullOrBlank() || pending == null) {
                call.respondRedirect("/?auth_error=${encQuery("Sessione Facebook non valida o scaduta")}")
                return@get
            }
            try {
                val baseUrl = call.resolvePublicBaseUrl(authService)
                val info = authService.completeFacebookCallback(code, baseUrl)
                val profile = playerRepository.upsertOAuthProfile(
                    provider = info.provider,
                    providerUserId = info.providerUserId,
                    nickname = info.name,
                    email = info.email,
                    avatarUrl = info.avatarUrl,
                    linkGuestPlayerId = pending.guestPlayerId
                )
                call.setSessionCookie(authService, profile.playerId)
                call.respondRedirect("/?auth_ok=facebook")
            } catch (e: Exception) {
                call.respondRedirect("/?auth_error=${encQuery(e.message ?: "Errore login Facebook")}")
            }
        }

        webSocket("/ws") {
            val verifiedId = authService.verifySessionCookie(call.request.cookies[AuthService.SESSION_COOKIE_NAME])
            val sessionId = gameManager.onClientConnected(this, verifiedPlayerId = verifiedId)
            try {
                for (frame in incoming) {
                    if (frame is Frame.Text) {
                        gameManager.handleMessage(sessionId, frame.readText())
                    }
                }
            } finally {
                gameManager.onClientDisconnected(sessionId)
            }
        }

        staticResources("/", "static", index = "index.html")
    }
}
