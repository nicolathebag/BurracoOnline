package com.example.burracoonline.server

import com.example.burracoonline.shared.engine.GameAction
import com.example.burracoonline.shared.model.GameMode
import com.example.burracoonline.shared.model.TurnPhase
import com.example.burracoonline.shared.protocol.AuthProvider
import com.example.burracoonline.shared.protocol.BurracoJson
import com.example.burracoonline.shared.protocol.ClientMessage
import com.example.burracoonline.shared.protocol.MatchHistoryEntry
import com.example.burracoonline.shared.protocol.ServerMessage
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameServerTest {

    private suspend fun io.ktor.client.plugins.websocket.DefaultClientWebSocketSession.sendMsg(msg: ClientMessage) {
        send(Frame.Text(BurracoJson.encodeToString(msg)))
    }

    private suspend inline fun <reified T : ServerMessage> io.ktor.client.plugins.websocket.DefaultClientWebSocketSession.awaitMsg(): T {
        return withTimeout(5000) {
            while (true) {
                val frame = incoming.receive()
                if (frame is Frame.Text) {
                    val decoded = BurracoJson.decodeFromString<ServerMessage>(frame.readText())
                    if (decoded is T) return@withTimeout decoded
                }
            }
            @Suppress("UNREACHABLE_CODE")
            error("Unreachable")
        }
    }

    @Test
    fun `health endpoint returns ok`() = testApplication {
        application { burracoModule(GameServerManager(botActionDelayMs = 50L)) }
        val response = client.get("/health")
        assertEquals(HttpStatusCode.OK, response.status)
        assertTrue(response.bodyAsText().contains("\"status\":\"ok\""))
    }

    @Test
    fun `pwa static assets and api info are served`() = testApplication {
        application { burracoModule(GameServerManager(botActionDelayMs = 50L)) }

        val index = client.get("/")
        assertEquals(HttpStatusCode.OK, index.status)
        val indexBody = index.bodyAsText()
        assertTrue(indexBody.contains("Burraco Online"))
        assertTrue(indexBody.contains("manifest.webmanifest"))
        assertTrue(indexBody.contains("flight-layer"))
        assertTrue(indexBody.contains("tooltip-box"))

        val info = client.get("/api/info")
        assertEquals(HttpStatusCode.OK, info.status)
        assertTrue(info.bodyAsText().contains("\"wsPath\":\"/ws\""))

        listOf(
            "/manifest.webmanifest",
            "/sw.js",
            "/styles.css",
            "/app.js",
            "/icons/icon-192.png",
            "/icons/icon-512.png",
            "/icons/icon.svg"
        ).forEach { path ->
            val res = client.get(path)
            assertEquals("Expected 200 OK for $path", HttpStatusCode.OK, res.status)
        }

        val appJs = client.get("/app.js").bodyAsText()
        assertTrue(appJs.contains("toggle-fullscreen"))
        assertTrue(appJs.contains("requestFullscreen"))
        assertTrue(appJs.contains("open_tables"))
        assertTrue(appJs.contains("share-link"))
        assertTrue(appJs.contains("copy-link"))
        assertTrue(appJs.contains("Solo tramite link"))
        assertTrue(appJs.contains("Classifica"))
        assertTrue(appJs.contains("Profilo"))
        assertTrue(appJs.contains("/auth/google"))
        assertTrue(appJs.contains("/auth/facebook"))
        assertTrue(appJs.contains("/auth/register"))
        assertTrue(appJs.contains("/auth/login"))
        assertTrue(appJs.contains("server_resources"))
        assertTrue(appJs.contains("traffic-light"))
        assertTrue(appJs.contains("Nuovi tavoli disponibili"))
        assertTrue(!appJs.contains("usedMemoryMb"))
        assertTrue(!appJs.contains("availableProcessors"))
        assertTrue(appJs.contains("set-show-discards"))
        assertTrue(appJs.contains("showAllDiscards"))
        assertTrue(!appJs.contains("set-discard-view"))
        assertTrue(appJs.contains("JOLLY"))
        assertTrue(!appJs.contains(">JOKER<"))
        assertTrue(!appJs.contains(">J</span>"))
        assertTrue(appJs.contains("computeGameAnimations"))
        assertTrue(appJs.contains("launchCardFlights"))
        assertTrue(appJs.contains("data-tooltip"))
        assertTrue(appJs.contains("Mazzo"))
        assertTrue(!appJs.contains("pin-badge", ignoreCase = true))
        assertTrue(!appJs.contains("tallone", ignoreCase = true))

        val stylesCss = client.get("/styles.css").bodyAsText()
        assertTrue(stylesCss.contains("cardDealIn"))
        assertTrue(stylesCss.contains("flying-card"))
        assertTrue(stylesCss.contains("#tooltip-box"))
    }

    @Test
    fun `enforces max tables limit and broadcasts server resources`() = testApplication {
        val manager = GameServerManager(botActionDelayMs = 50L, maxTablesOverride = 1)
        application { burracoModule(manager = manager) }
        val wsClient = createClient { install(WebSockets) }

        val initialRes = client.get("/api/resources").bodyAsText()
        assertTrue(initialRes.contains("\"activeTables\":0"))
        assertTrue(initialRes.contains("\"maxTables\":1"))
        assertTrue(initialRes.contains("\"level\":\"OPTIMAL\""))

        coroutineScope {
            val codeReady = kotlinx.coroutines.CompletableDeferred<String>()
            val bobDone = kotlinx.coroutines.CompletableDeferred<Unit>()

            val aliceJob = async {
                wsClient.webSocket("/ws") {
                    sendMsg(ClientMessage.Authenticate("Alice"))
                    awaitMsg<ServerMessage.Authenticated>()
                    awaitMsg<ServerMessage.OpenTablesUpdated>()
                    val r0 = awaitMsg<ServerMessage.ServerResourcesUpdated>().resources
                    assertEquals(0, r0.activeTables)

                    sendMsg(ClientMessage.CreateRoom(GameMode.ONE_VS_ONE, isPublic = true, tableName = "Tavolo Unico"))
                    val room = awaitMsg<ServerMessage.RoomUpdated>().room
                    val r1 = awaitMsg<ServerMessage.ServerResourcesUpdated>().resources
                    assertEquals(1, r1.activeTables)
                    assertEquals(0, r1.availableTables)
                    assertEquals(com.example.burracoonline.shared.protocol.CapacityLevel.FULL, r1.level)
                    assertTrue(!r1.warningMessage.isNullOrBlank())

                    codeReady.complete(room.roomCode)
                    bobDone.await()
                }
            }

            val bobJob = async {
                val code = codeReady.await()
                wsClient.webSocket("/ws") {
                    sendMsg(ClientMessage.Authenticate("Bob"))
                    awaitMsg<ServerMessage.Authenticated>()
                    awaitMsg<ServerMessage.OpenTablesUpdated>()
                    val rFull = awaitMsg<ServerMessage.ServerResourcesUpdated>().resources
                    assertEquals(com.example.burracoonline.shared.protocol.CapacityLevel.FULL, rFull.level)

                    sendMsg(ClientMessage.CreateRoom(GameMode.ONE_VS_ONE, isPublic = true, tableName = "Secondo Tavolo"))
                    val err = awaitMsg<ServerMessage.ErrorMessage>()
                    assertTrue(err.message.contains("Limite", ignoreCase = true))

                    val stillOne = client.get("/api/resources").bodyAsText()
                    assertTrue(stillOne.contains("\"activeTables\":1"))

                    // Existing open table can still be joined
                    sendMsg(ClientMessage.JoinRoom(code))
                    val joined = awaitMsg<ServerMessage.RoomUpdated>().room
                    assertEquals(2, joined.seats.count { it.playerId != null })
                    bobDone.complete(Unit)
                }
            }

            aliceJob.await()
            bobJob.await()
        }
    }

    @Test
    fun `auth providers profile leaderboard and logout endpoints work`() = testApplication {
        val repo = FilePlayerRepository(null)
        val authConfig = AuthConfig(
            publicBaseUrl = "http://localhost:8080",
            sessionSecret = "test-secret-key-for-hmac-12345",
            googleClientId = null,
            googleClientSecret = null,
            facebookAppId = null,
            facebookAppSecret = null
        )
        val authService = AuthService(authConfig)

        val guest = repo.ensureGuestProfile("g1", "Mario")
        repo.recordRoundBurracos("g1", clean = 1, semiClean = 1, dirty = 0)
        repo.recordMatchResult(
            "g1",
            MatchHistoryEntry("m1", GameMode.ONE_VS_ONE, won = true, score = 1050, eloDelta = 20, eloAfter = 1220, opponentSummary = "Luigi", timestampMs = 1000L),
            pointsScored = 1050
        )
        assertEquals("g1", guest.playerId)

        // Upgrade guest via Google OAuth upsert preserving stats
        val linked = repo.upsertOAuthProfile(
            provider = AuthProvider.GOOGLE,
            providerUserId = "google-sub-123",
            nickname = "Mario Rossi",
            email = "mario@example.com",
            avatarUrl = "https://example.com/avatar.png",
            linkGuestPlayerId = "g1"
        )
        assertEquals("g1", linked.playerId)
        assertEquals(AuthProvider.GOOGLE, linked.provider)
        assertEquals(1220, linked.elo)
        assertEquals(1, linked.wins)

        // Cookie signing & tamper check
        val signed = authService.signSessionCookie("g1")
        assertEquals("g1", authService.verifySessionCookie(signed))
        assertEquals(null, authService.verifySessionCookie("${signed}tampered"))

        application {
            burracoModule(
                manager = GameServerManager(botActionDelayMs = 50L, playerRepository = repo),
                playerRepository = repo,
                authService = authService
            )
        }

        val providers = client.get("/auth/providers")
        assertEquals(HttpStatusCode.OK, providers.status)
        assertTrue(providers.bodyAsText().contains("\"google\":false"))

        val meGuest = client.get("/auth/me?guestId=g1")
        assertEquals(HttpStatusCode.OK, meGuest.status)
        assertTrue(meGuest.bodyAsText().contains("Mario Rossi"))
        assertTrue(meGuest.bodyAsText().contains("1220"))

        val leaderboard = client.get("/api/leaderboard")
        assertEquals(HttpStatusCode.OK, leaderboard.status)
        assertTrue(leaderboard.bodyAsText().contains("Mario Rossi"))
        assertTrue(leaderboard.bodyAsText().contains("\"totalBurracos\":2"))

        val logout = client.post("/auth/logout")
        assertEquals(HttpStatusCode.OK, logout.status)
    }

    @Test
    fun `email register login duplicate check and wrong password rejection`() = testApplication {
        val repo = FilePlayerRepository(null)
        val authService = AuthService(
            AuthConfig(
                publicBaseUrl = "http://localhost:8080",
                sessionSecret = "test-secret-email-auth-987654",
                googleClientId = null,
                googleClientSecret = null,
                facebookAppId = null,
                facebookAppSecret = null
            )
        )
        repo.ensureGuestProfile("guest_e1", "Giulia")
        repo.recordMatchResult(
            "guest_e1",
            MatchHistoryEntry("me1", GameMode.ONE_VS_ONE, won = true, score = 1100, eloDelta = 25, eloAfter = 1225, opponentSummary = "Marco", timestampMs = 2000L),
            pointsScored = 1100
        )

        application {
            burracoModule(
                manager = GameServerManager(botActionDelayMs = 50L, playerRepository = repo),
                playerRepository = repo,
                authService = authService
            )
        }

        // Register upgrading guest_e1 -> keeps ELO 1225
        val regResp = client.post("/auth/register") {
            headers.append("Content-Type", "application/json")
            setBody("""{"email":"giulia@example.com","password":"secret123","nickname":"GiuliaPro","guestPlayerId":"guest_e1"}""")
        }
        assertEquals(HttpStatusCode.OK, regResp.status)
        val regBody = regResp.bodyAsText()
        assertTrue(regBody.contains("\"authenticated\":true"))
        assertTrue(regBody.contains("\"provider\":\"EMAIL\""))
        assertTrue(regBody.contains("\"elo\":1225"))
        assertTrue(regBody.contains("GiuliaPro"))

        // Duplicate email -> 409 Conflict
        val dupResp = client.post("/auth/register") {
            headers.append("Content-Type", "application/json")
            setBody("""{"email":"GIULIA@example.com","password":"other123","nickname":"Dup"}""")
        }
        assertEquals(HttpStatusCode.Conflict, dupResp.status)

        // Wrong password -> 401 Unauthorized
        val badLogin = client.post("/auth/login") {
            headers.append("Content-Type", "application/json")
            setBody("""{"email":"giulia@example.com","password":"wrongpassword"}""")
        }
        assertEquals(HttpStatusCode.Unauthorized, badLogin.status)

        // Correct login -> 200 OK + session cookie
        val okLogin = client.post("/auth/login") {
            headers.append("Content-Type", "application/json")
            setBody("""{"email":"giulia@example.com","password":"secret123"}""")
        }
        assertEquals(HttpStatusCode.OK, okLogin.status)
        val setCookie = okLogin.headers["Set-Cookie"].orEmpty()
        assertTrue(setCookie.contains("burraco_session="))
        val cookiePair = setCookie.substringBefore(';')

        val meResp = client.get("/auth/me") {
            headers.append("Cookie", cookiePair)
        }
        assertEquals(HttpStatusCode.OK, meResp.status)
        assertTrue(meResp.bodyAsText().contains("\"authenticated\":true"))
        assertTrue(meResp.bodyAsText().contains("\"provider\":\"EMAIL\""))
    }

    @Test
    fun `public open tables are listed for guests and removed when game starts`() = testApplication {
        application { burracoModule(GameServerManager(botActionDelayMs = 50L)) }
        val wsClient = createClient { install(WebSockets) }

        coroutineScope {
            val tableCreated = kotlinx.coroutines.CompletableDeferred<String>()
            val bobJoined = kotlinx.coroutines.CompletableDeferred<Unit>()
            val aliceDone = kotlinx.coroutines.CompletableDeferred<Unit>()

            val aliceJob = async {
                wsClient.webSocket("/ws") {
                    sendMsg(ClientMessage.Authenticate("Alice"))
                    awaitMsg<ServerMessage.Authenticated>()
                    awaitMsg<ServerMessage.OpenTablesUpdated>()

                    sendMsg(
                        ClientMessage.CreateRoom(
                            mode = GameMode.TWO_VS_TWO,
                            targetScore = 1005,
                            isPublic = true,
                            tableName = "Tavolo Serale"
                        )
                    )
                    val room = awaitMsg<ServerMessage.RoomUpdated>().room
                    assertEquals("Tavolo Serale", room.tableName)
                    assertTrue(room.isPublic)
                    tableCreated.complete(room.roomCode)

                    bobJoined.await()
                    sendMsg(ClientMessage.FillWithBotsAndStart)
                    awaitMsg<ServerMessage.GameStateUpdated>()
                    aliceDone.complete(Unit)
                }
            }

            val bobJob = async {
                val code = tableCreated.await()
                val httpTables = client.get("/api/tables").bodyAsText()
                assertTrue(httpTables.contains("Tavolo Serale"))

                wsClient.webSocket("/ws") {
                    sendMsg(ClientMessage.Authenticate("Bob"))
                    awaitMsg<ServerMessage.Authenticated>()
                    val open = awaitMsg<ServerMessage.OpenTablesUpdated>().tables
                    assertEquals(1, open.size)
                    assertEquals("Tavolo Serale", open.first().tableName)
                    assertEquals(1, open.first().seatedCount)
                    assertEquals(4, open.first().maxPlayers)

                    sendMsg(ClientMessage.JoinRoom(code))
                    val afterJoin = withTimeout(5000) {
                        var list = open
                        while (list.firstOrNull()?.seatedCount != 2) {
                            list = awaitMsg<ServerMessage.OpenTablesUpdated>().tables
                        }
                        list
                    }
                    assertEquals(2, afterJoin.first().seatedCount)
                    bobJoined.complete(Unit)

                    aliceDone.await()
                    val afterStart = withTimeout(5000) {
                        var list = afterJoin
                        while (list.isNotEmpty()) {
                            list = awaitMsg<ServerMessage.OpenTablesUpdated>().tables
                        }
                        list
                    }
                    assertTrue(afterStart.isEmpty())
                }
            }

            aliceJob.await()
            bobJob.await()
        }
    }

    @Test
    fun `private link-only table is hidden from lobby but previewable and joinable by code`() = testApplication {
        application { burracoModule(GameServerManager(botActionDelayMs = 50L)) }
        val wsClient = createClient { install(WebSockets) }

        coroutineScope {
            val codeReady = kotlinx.coroutines.CompletableDeferred<String>()
            val bobDone = kotlinx.coroutines.CompletableDeferred<Unit>()

            val aliceJob = async {
                wsClient.webSocket("/ws") {
                    sendMsg(ClientMessage.Authenticate("Alice"))
                    awaitMsg<ServerMessage.Authenticated>()
                    awaitMsg<ServerMessage.OpenTablesUpdated>()

                    sendMsg(
                        ClientMessage.CreateRoom(
                            mode = GameMode.ONE_VS_ONE,
                            targetScore = 1005,
                            isPublic = false,
                            tableName = "Tavolo Privato"
                        )
                    )
                    val room = awaitMsg<ServerMessage.RoomUpdated>().room
                    assertTrue(!room.isPublic)
                    codeReady.complete(room.roomCode)
                    bobDone.await()
                }
            }

            val bobJob = async {
                val code = codeReady.await()
                val publicList = client.get("/api/tables").bodyAsText()
                assertTrue(!publicList.contains("Tavolo Privato"))

                val preview = client.get("/api/tables/$code")
                assertEquals(HttpStatusCode.OK, preview.status)
                assertTrue(preview.bodyAsText().contains("Tavolo Privato"))

                val missing = client.get("/api/tables/NOPE99")
                assertEquals(HttpStatusCode.NotFound, missing.status)

                wsClient.webSocket("/ws") {
                    sendMsg(ClientMessage.Authenticate("Bob"))
                    awaitMsg<ServerMessage.Authenticated>()
                    val open = awaitMsg<ServerMessage.OpenTablesUpdated>().tables
                    assertTrue(open.isEmpty())

                    sendMsg(ClientMessage.JoinRoom(code))
                    val joined = awaitMsg<ServerMessage.RoomUpdated>().room
                    assertEquals(code, joined.roomCode)
                    assertEquals(2, joined.seats.count { it.playerId != null })
                    bobDone.complete(Unit)
                }
            }

            aliceJob.await()
            bobJob.await()
        }
    }

    @Test
    fun `two clients create join start and take turn in 1v1 room`() = testApplication {
        application { burracoModule(GameServerManager(botActionDelayMs = 50L)) }
        val wsClient = createClient { install(WebSockets) }

        coroutineScope {
            val codeDeferred = kotlinx.coroutines.CompletableDeferred<String>()
            val bobJoinedDeferred = kotlinx.coroutines.CompletableDeferred<Unit>()
            var aliceHandIds = emptySet<Int>()
            var bobHandIds = emptySet<Int>()

            val aliceJob = async {
                wsClient.webSocket("/ws") {
                    sendMsg(ClientMessage.Authenticate("Alice"))
                    awaitMsg<ServerMessage.Authenticated>()
                    sendMsg(ClientMessage.CreateRoom(GameMode.ONE_VS_ONE))
                    val created = awaitMsg<ServerMessage.RoomUpdated>()
                    codeDeferred.complete(created.room.roomCode)

                    bobJoinedDeferred.await()
                    sendMsg(ClientMessage.StartRoomGame)

                    val state1 = awaitMsg<ServerMessage.GameStateUpdated>().state
                    assertEquals(11, state1.myHand.size)
                    assertEquals(2, state1.players.size)
                    assertTrue(state1.players.all { it.cardCount == 11 })
                    assertTrue(state1.isMyTurn)
                    assertEquals(TurnPhase.WAITING_DRAW, state1.phase)

                    sendMsg(ClientMessage.PerformAction(GameAction.DrawFromDeck))
                    val state2 = awaitMsg<ServerMessage.GameStateUpdated>().state
                    assertEquals(12, state2.myHand.size)
                    assertEquals(TurnPhase.PLAYING, state2.phase)

                    val discardId = state2.myHand.first().id
                    sendMsg(ClientMessage.PerformAction(GameAction.Discard(discardId)))
                    val state3 = awaitMsg<ServerMessage.GameStateUpdated>().state
                    assertEquals(11, state3.myHand.size)
                    assertTrue(!state3.isMyTurn)
                    aliceHandIds = state1.myHand.map { it.id }.toSet()
                }
            }

            val bobJob = async {
                val code = codeDeferred.await()
                wsClient.webSocket("/ws") {
                    sendMsg(ClientMessage.Authenticate("Bob"))
                    awaitMsg<ServerMessage.Authenticated>()
                    sendMsg(ClientMessage.JoinRoom(code))
                    awaitMsg<ServerMessage.RoomUpdated>()
                    bobJoinedDeferred.complete(Unit)

                    val bobState1 = awaitMsg<ServerMessage.GameStateUpdated>().state
                    assertEquals(11, bobState1.myHand.size)
                    assertTrue(!bobState1.isMyTurn)

                    // Wait until turn passes to Bob after Alice draws and discards
                    val bobTurnState = withTimeout(5000) {
                        var current = bobState1
                        while (!current.isMyTurn) {
                            current = awaitMsg<ServerMessage.GameStateUpdated>().state
                        }
                        current
                    }
                    assertTrue(bobTurnState.isMyTurn)
                    assertEquals(TurnPhase.WAITING_DRAW, bobTurnState.phase)
                    bobHandIds = bobState1.myHand.map { it.id }.toSet()
                }
            }

            aliceJob.await()
            bobJob.await()
            assertEquals(11, aliceHandIds.size)
            assertEquals(11, bobHandIds.size)
            assertTrue(aliceHandIds.intersect(bobHandIds).isEmpty())
            assertNotEquals(aliceHandIds, bobHandIds)
        }
    }

    @Test
    fun `three clients matchmake into FIBUR 18 plus 11 game`() = testApplication {
        application { burracoModule(GameServerManager(botActionDelayMs = 50L)) }
        val wsClient = createClient { install(WebSockets) }

        coroutineScope {
            val jobs = listOf("P1", "P2", "P3").map { name ->
                async {
                    wsClient.webSocket("/ws") {
                        sendMsg(ClientMessage.Authenticate(name))
                        awaitMsg<ServerMessage.Authenticated>()
                        sendMsg(ClientMessage.JoinMatchmaking(GameMode.THREE_PLAYERS))
                        val gameState = awaitMsg<ServerMessage.GameStateUpdated>().state
                        assertEquals(GameMode.THREE_PLAYERS, gameState.mode)
                        assertEquals(listOf(18, 11), gameState.remainingPotSizes)
                        assertEquals(11, gameState.myHand.size)
                        assertEquals(3, gameState.players.size)
                    }
                }
            }
            jobs.forEach { it.await() }
        }
    }
}
