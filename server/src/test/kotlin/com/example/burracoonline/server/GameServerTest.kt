package com.example.burracoonline.server

import com.example.burracoonline.shared.engine.GameAction
import com.example.burracoonline.shared.model.GameMode
import com.example.burracoonline.shared.model.TurnPhase
import com.example.burracoonline.shared.protocol.BurracoJson
import com.example.burracoonline.shared.protocol.ClientMessage
import com.example.burracoonline.shared.protocol.ServerMessage
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.get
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
