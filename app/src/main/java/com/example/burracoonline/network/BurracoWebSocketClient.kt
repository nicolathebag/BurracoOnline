package com.example.burracoonline.network

import com.example.burracoonline.shared.protocol.BurracoJson
import com.example.burracoonline.shared.protocol.ClientMessage
import com.example.burracoonline.shared.protocol.ServerMessage
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import java.util.concurrent.TimeUnit

internal fun normalizeWebSocketUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""

    val withWsScheme = when {
        trimmed.startsWith("https://", ignoreCase = true) -> "wss://" + trimmed.substring(8)
        trimmed.startsWith("http://", ignoreCase = true) -> "ws://" + trimmed.substring(7)
        trimmed.startsWith("wss://", ignoreCase = true) -> "wss://" + trimmed.substring(6)
        trimmed.startsWith("ws://", ignoreCase = true) -> "ws://" + trimmed.substring(5)
        trimmed.contains("://") -> trimmed
        else -> "wss://$trimmed"
    }

    val cleaned = withWsScheme.trimEnd('/')
    val schemeEnd = cleaned.indexOf("://")
    val pathStart = if (schemeEnd >= 0) cleaned.indexOf('/', schemeEnd + 3) else -1
    val hasWsPath = if (pathStart >= 0) {
        cleaned.substring(pathStart).endsWith("/ws", ignoreCase = true)
    } else {
        false
    }

    return if (hasWsPath) cleaned else "$cleaned/ws"
}

enum class ConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR
}

class BurracoWebSocketClient {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val httpClient = HttpClient(OkHttp) {
        engine {
            config {
                connectTimeout(65, TimeUnit.SECONDS)
                readTimeout(0, TimeUnit.SECONDS)
                pingInterval(20, TimeUnit.SECONDS)
            }
        }
        install(WebSockets)
    }

    private var connectionJob: Job? = null
    private var activeSession: DefaultClientWebSocketSession? = null

    private val _status = MutableStateFlow(ConnectionStatus.DISCONNECTED)
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    private val _messages = MutableSharedFlow<ServerMessage>(extraBufferCapacity = 64)
    val messages: SharedFlow<ServerMessage> = _messages.asSharedFlow()

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    fun isConnected(): Boolean = _status.value == ConnectionStatus.CONNECTED && activeSession != null

    fun connectAndAuthenticate(
        serverUrl: String,
        nickname: String,
        existingPlayerId: String?,
        onConnected: (suspend () -> Unit)? = null
    ) {
        val cleanUrl = normalizeWebSocketUrl(serverUrl)
        if (cleanUrl.isEmpty()) {
            _status.value = ConnectionStatus.ERROR
            scope.launch { _errors.emit("Inserisci un URL server valido") }
            return
        }

        if (isConnected()) {
            scope.launch {
                send(ClientMessage.Authenticate(nickname = nickname, existingPlayerId = existingPlayerId))
                onConnected?.invoke()
            }
            return
        }

        disconnect()
        _status.value = ConnectionStatus.CONNECTING

        connectionJob = scope.launch {
            try {
                httpClient.webSocket(urlString = cleanUrl) {
                    activeSession = this
                    _status.value = ConnectionStatus.CONNECTED

                    send(ClientMessage.Authenticate(nickname = nickname, existingPlayerId = existingPlayerId))
                    onConnected?.invoke()

                    for (frame in incoming) {
                        if (frame is Frame.Text) {
                            val decoded = runCatching {
                                BurracoJson.decodeFromString<ServerMessage>(frame.readText())
                            }.getOrNull()
                            if (decoded != null) {
                                _messages.emit(decoded)
                            }
                        }
                    }
                }
                if (_status.value == ConnectionStatus.CONNECTED) {
                    _status.value = ConnectionStatus.DISCONNECTED
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _status.value = ConnectionStatus.ERROR
                _errors.emit("Connessione fallita: ${e.message ?: "server non raggiungibile"}")
            } finally {
                activeSession = null
                if (_status.value == ConnectionStatus.CONNECTING) {
                    _status.value = ConnectionStatus.DISCONNECTED
                }
            }
        }
    }

    suspend fun send(message: ClientMessage): Boolean {
        val session = activeSession ?: return false
        return runCatching {
            session.send(Frame.Text(BurracoJson.encodeToString(message)))
        }.isSuccess
    }

    fun sendAsync(message: ClientMessage) {
        scope.launch {
            val ok = send(message)
            if (!ok) {
                _errors.emit("Non connesso al server")
            }
        }
    }

    fun disconnect() {
        val oldSession = activeSession
        activeSession = null
        connectionJob?.cancel()
        connectionJob = null
        _status.value = ConnectionStatus.DISCONNECTED
        if (oldSession != null) {
            scope.launch {
                runCatching { oldSession.close() }
            }
        }
    }

    fun close() {
        disconnect()
        httpClient.close()
    }
}
