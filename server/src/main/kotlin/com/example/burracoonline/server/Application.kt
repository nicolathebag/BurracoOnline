package com.example.burracoonline.server

import com.example.burracoonline.shared.protocol.BurracoJson
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.http.content.staticResources
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Duration.Companion.seconds

fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    embeddedServer(Netty, port = port, host = "0.0.0.0") {
        burracoModule()
    }.start(wait = true)
}

fun Application.burracoModule(manager: GameServerManager = GameServerManager()) {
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
            val (roomsCount, playersCount) = manager.healthInfo()
            val payload = buildJsonObject {
                put("status", "ok")
                put("rooms", roomsCount)
                put("players", playersCount)
            }.toString()
            call.respondText(payload, ContentType.Application.Json, HttpStatusCode.OK)
        }

        get("/api/tables") {
            val payload = BurracoJson.encodeToString(manager.openTablesSnapshot())
            call.respondText(payload, ContentType.Application.Json, HttpStatusCode.OK)
        }

        get("/api/tables/{code}") {
            val code = call.parameters["code"].orEmpty()
            val preview = manager.tablePreview(code)
            if (preview == null) {
                val err = buildJsonObject {
                    put("error", "Tavolo non trovato o già iniziato")
                }.toString()
                call.respondText(err, ContentType.Application.Json, HttpStatusCode.NotFound)
            } else {
                call.respondText(BurracoJson.encodeToString(preview), ContentType.Application.Json, HttpStatusCode.OK)
            }
        }

        webSocket("/ws") {
            val sessionId = manager.onClientConnected(this)
            try {
                for (frame in incoming) {
                    if (frame is Frame.Text) {
                        manager.handleMessage(sessionId, frame.readText())
                    }
                }
            } finally {
                manager.onClientDisconnected(sessionId)
            }
        }

        staticResources("/", "static", index = "index.html")
    }
}
