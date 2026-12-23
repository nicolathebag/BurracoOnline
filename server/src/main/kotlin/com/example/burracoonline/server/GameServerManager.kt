package com.example.burracoonline.server

import com.example.burracoonline.shared.bot.BurracoBot
import com.example.burracoonline.shared.engine.BurracoEngine
import com.example.burracoonline.shared.engine.EloCalculator
import com.example.burracoonline.shared.engine.EngineResult
import com.example.burracoonline.shared.model.BurracoGameState
import com.example.burracoonline.shared.model.BurracoType
import com.example.burracoonline.shared.model.GameMode
import com.example.burracoonline.shared.model.PlayerSeat
import com.example.burracoonline.shared.model.TurnPhase
import com.example.burracoonline.shared.protocol.AuthProvider
import com.example.burracoonline.shared.protocol.BurracoJson
import com.example.burracoonline.shared.protocol.CapacityLevel
import com.example.burracoonline.shared.protocol.ClientMessage
import com.example.burracoonline.shared.protocol.MatchHistoryEntry
import com.example.burracoonline.shared.protocol.OpenTableInfo
import com.example.burracoonline.shared.protocol.RoomSeatInfo
import com.example.burracoonline.shared.protocol.RoomSnapshot
import com.example.burracoonline.shared.protocol.ServerMessage
import com.example.burracoonline.shared.protocol.ServerResourcesStatus
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import java.util.UUID
import kotlin.random.Random

class GameServerManager(
    private val turnTimeoutSeconds: Int = 60,
    private val botActionDelayMs: Long = 800L,
    private val disconnectedGraceSeconds: Int = 15,
    private val playerRepository: PlayerRepository = FilePlayerRepository(null),
    private val maxTablesOverride: Int? = System.getenv("MAX_TABLES")?.toIntOrNull()?.takeIf { it > 0 },
    private val maxRamUsagePercentToCreate: Int = 88
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()

    private class ClientSession(
        val sessionId: String,
        var playerId: String? = null,
        var verifiedSessionPlayerId: String? = null,
        var nickname: String = "Giocatore",
        var provider: AuthProvider = AuthProvider.GUEST,
        var elo: Int = EloCalculator.INITIAL_ELO,
        var avatarUrl: String? = null,
        var gamesPlayed: Int = 0,
        val ws: DefaultWebSocketSession
    )

    private class QueuedPlayer(
        val playerId: String,
        val nickname: String,
        val targetScore: Int,
        val elo: Int,
        val avatarUrl: String?,
        val gamesPlayed: Int,
        val showAllDiscards: Boolean = false
    )

    private class RoomSeat(
        val seatIndex: Int,
        var playerId: String? = null,
        var name: String? = null,
        var isBot: Boolean = false,
        var connected: Boolean = false,
        var elo: Int = EloCalculator.INITIAL_ELO,
        var avatarUrl: String? = null,
        var gamesPlayed: Int = 0
    )

    private class ManagedRoom(
        val roomCode: String,
        val tableName: String,
        val isPublic: Boolean,
        val mode: GameMode,
        val targetScore: Int,
        var hostPlayerId: String,
        val seats: MutableList<RoomSeat>,
        val showAllDiscards: Boolean = false,
        var gameState: BurracoGameState? = null,
        var turnRemainingSeconds: Int = 60,
        var tickJob: Job? = null,
        var disconnectedSinceMs: MutableMap<String, Long> = mutableMapOf(),
        var lastRecordedRound: Int = 0,
        var matchRecorded: Boolean = false
    )

    private data class RoundBurracoRecord(val playerId: String, val clean: Int, val semiClean: Int, val dirty: Int)
    private data class MatchDeltaRecord(val playerId: String, val entry: MatchHistoryEntry, val pointsScored: Int)
    private data class PendingStatsRecord(
        val roomCode: String,
        val roundBurracos: List<RoundBurracoRecord>,
        val matchDeltas: List<MatchDeltaRecord>
    )

    private val sessionsBySessionId = mutableMapOf<String, ClientSession>()
    private val sessionByPlayerId = mutableMapOf<String, ClientSession>()
    private val playerRoomCode = mutableMapOf<String, String>()
    private val matchmakingQueues = GameMode.entries.associateWith { mutableListOf<QueuedPlayer>() }
    private val rooms = mutableMapOf<String, ManagedRoom>()

    suspend fun healthInfo(): Pair<Int, Int> = mutex.withLock {
        rooms.size to sessionByPlayerId.size
    }

    suspend fun openTablesSnapshot(): List<OpenTableInfo> = mutex.withLock {
        buildOpenTablesLocked()
    }

    suspend fun resourcesSnapshot(): ServerResourcesStatus = mutex.withLock {
        computeResourcesLocked()
    }

    private fun computeMaxTables(maxMemoryMb: Long, processors: Int): Int {
        maxTablesOverride?.let { return it }
        val byRam = ((maxMemoryMb - 120L).coerceAtLeast(24L) / 10L).toInt().coerceIn(6, 100)
        val byCpu = (processors.coerceAtLeast(1) * 30).coerceIn(20, 150)
        return minOf(byRam, byCpu)
    }

    private fun computeResourcesLocked(): ServerResourcesStatus {
        val rt = Runtime.getRuntime()
        val maxMemBytes = rt.maxMemory().coerceAtLeast(1L)
        val usedMemBytes = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
        val maxMemoryMb = maxMemBytes / (1024L * 1024L)
        val usedMemoryMb = usedMemBytes / (1024L * 1024L)
        val memPercent = ((usedMemBytes.toDouble() / maxMemBytes.toDouble()) * 100.0).toInt().coerceIn(0, 100)
        val processors = rt.availableProcessors().coerceAtLeast(1)

        val activeTables = rooms.size
        val maxTables = computeMaxTables(maxMemoryMb, processors)
        val availableTables = (maxTables - activeTables).coerceAtLeast(0)
        val activePlayers = sessionByPlayerId.size
        val tableRatio = activeTables.toDouble() / maxTables.coerceAtLeast(1)

        val (level, warning) = when {
            activeTables >= maxTables -> {
                CapacityLevel.FULL to "Limite massimo raggiunto ($activeTables/$maxTables tavoli attivi). Siediti a un tavolo aperto o riprova tra poco!"
            }
            memPercent >= maxRamUsagePercentToCreate -> {
                CapacityLevel.FULL to "Risorse server quasi esaurite (RAM al $memPercent%). Siediti a un tavolo aperto o riprova tra poco!"
            }
            tableRatio >= 0.70 || memPercent >= 75 -> {
                CapacityLevel.HIGH to "Server quasi pieno: $activeTables/$maxTables tavoli attivi (RAM $memPercent%)."
            }
            else -> CapacityLevel.OPTIMAL to null
        }

        return ServerResourcesStatus(
            activeTables = activeTables,
            maxTables = maxTables,
            availableTables = availableTables,
            activePlayers = activePlayers,
            usedMemoryMb = usedMemoryMb,
            maxMemoryMb = maxMemoryMb,
            memoryUsagePercent = memPercent,
            availableProcessors = processors,
            level = level,
            warningMessage = warning
        )
    }

    private fun queueResourcesBroadcastLocked(
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ) {
        val msg = ServerMessage.ServerResourcesUpdated(computeResourcesLocked())
        for (session in sessionsBySessionId.values) {
            pending.add(session.ws to msg)
        }
    }

    suspend fun tablePreview(roomCode: String): OpenTableInfo? = mutex.withLock {
        val code = roomCode.trim().uppercase()
        val room = rooms[code] ?: return@withLock null
        if (room.gameState != null) return@withLock null
        room.toTableInfo()
    }

    private fun ManagedRoom.toTableInfo(): OpenTableInfo {
        val hostSeat = seats.firstOrNull { it.playerId == hostPlayerId }
            ?: seats.firstOrNull { it.playerId != null }
        return OpenTableInfo(
            roomCode = roomCode,
            tableName = tableName,
            hostName = hostSeat?.name ?: "Host",
            mode = mode,
            targetScore = targetScore,
            seatedCount = seats.count { it.playerId != null },
            maxPlayers = mode.playerCount,
            hostElo = hostSeat?.elo ?: EloCalculator.INITIAL_ELO,
            hostAvatarUrl = hostSeat?.avatarUrl,
            showAllDiscards = showAllDiscards
        )
    }

    suspend fun onClientConnected(ws: DefaultWebSocketSession, verifiedPlayerId: String? = null): String {
        val sessionId = UUID.randomUUID().toString()
        mutex.withLock {
            sessionsBySessionId[sessionId] = ClientSession(
                sessionId = sessionId,
                verifiedSessionPlayerId = verifiedPlayerId,
                ws = ws
            )
        }
        return sessionId
    }

    suspend fun onClientDisconnected(sessionId: String) {
        val pendingBroadcasts = mutableListOf<Pair<DefaultWebSocketSession, ServerMessage>>()
        mutex.withLock {
            val session = sessionsBySessionId.remove(sessionId) ?: return
            val playerId = session.playerId ?: return
            if (sessionByPlayerId[playerId]?.sessionId == sessionId) {
                sessionByPlayerId.remove(playerId)
            }
            removeFromQueuesLocked(playerId, pendingBroadcasts)

            val roomCode = playerRoomCode[playerId] ?: return
            val room = rooms[roomCode] ?: return
            val seat = room.seats.firstOrNull { it.playerId == playerId } ?: return
            seat.connected = false
            room.disconnectedSinceMs[playerId] = System.currentTimeMillis()

            room.gameState?.let { gs ->
                room.gameState = gs.copy(
                    players = gs.players.map { if (it.playerId == playerId) it.copy(connected = false) else it }
                )
            }

            if (room.gameState == null && room.seats.none { it.connected && !it.isBot }) {
                room.tickJob?.cancel()
                rooms.remove(roomCode)
                room.seats.forEach { it.playerId?.let { id -> playerRoomCode.remove(id) } }
                queueOpenTablesBroadcastLocked(pendingBroadcasts)
            } else {
                queueRoomBroadcastLocked(room, pendingBroadcasts)
                if (room.gameState != null) {
                    queueGameStateBroadcastLocked(room, pendingBroadcasts)
                }
            }
            queueResourcesBroadcastLocked(pendingBroadcasts)
        }
        dispatchMessages(pendingBroadcasts)
    }

    suspend fun handleMessage(sessionId: String, rawText: String) {
        val msg = try {
            BurracoJson.decodeFromString<ClientMessage>(rawText)
        } catch (e: Exception) {
            val ws = mutex.withLock { sessionsBySessionId[sessionId]?.ws } ?: return
            sendSafe(ws, ServerMessage.ErrorMessage("Messaggio non valido: ${e.message}"))
            return
        }

        // Handle profile lookup/creation outside the room mutex
        val authProfile = if (msg is ClientMessage.Authenticate) {
            val verifiedId = mutex.withLock { sessionsBySessionId[sessionId]?.verifiedSessionPlayerId }
            val sanitizedName = msg.nickname.trim().take(18).ifEmpty { "Giocatore" }
            if (verifiedId != null) {
                val existing = playerRepository.getProfile(verifiedId)
                if (existing != null) {
                    if (msg.nickname.isNotBlank() && sanitizedName != existing.nickname && existing.provider == AuthProvider.GUEST) {
                        playerRepository.updateNickname(verifiedId, sanitizedName) ?: existing
                    } else {
                        existing
                    }
                } else {
                    playerRepository.ensureGuestProfile(verifiedId, sanitizedName)
                }
            } else {
                val targetId = msg.existingPlayerId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                playerRepository.ensureGuestProfile(targetId, sanitizedName)
            }
        } else null

        val pending = mutableListOf<Pair<DefaultWebSocketSession, ServerMessage>>()
        var pendingStats: PendingStatsRecord? = null
        mutex.withLock {
            val session = sessionsBySessionId[sessionId] ?: return
            when (msg) {
                is ClientMessage.Authenticate -> handleAuthLocked(session, authProfile!!, pending)
                is ClientMessage.CreateRoom -> handleCreateRoomLocked(session, msg, pending)
                is ClientMessage.ListOpenTables -> {
                    pending.add(session.ws to ServerMessage.OpenTablesUpdated(buildOpenTablesLocked()))
        pending.add(session.ws to ServerMessage.ServerResourcesUpdated(computeResourcesLocked()))
                }
                is ClientMessage.JoinRoom -> handleJoinRoomLocked(session, msg, pending)
                is ClientMessage.LeaveRoom -> handleLeaveRoomLocked(session, pending)
                is ClientMessage.SwapSeat -> handleSwapSeatLocked(session, msg, pending)
                is ClientMessage.StartRoomGame -> handleStartRoomLocked(session, fillWithBots = false, pending)
                is ClientMessage.FillWithBotsAndStart -> handleStartRoomLocked(session, fillWithBots = true, pending)
                is ClientMessage.JoinMatchmaking -> handleJoinMatchmakingLocked(session, msg, pending)
                is ClientMessage.LeaveMatchmaking -> {
                    val playerId = session.playerId ?: return
                    removeFromQueuesLocked(playerId, pending)
                    pending.add(session.ws to ServerMessage.RoomLeft)
                }
                is ClientMessage.PerformAction -> pendingStats = handleGameActionLocked(session, msg, pending)
                is ClientMessage.RequestNextRound -> handleNextRoundLocked(session, pending)
                is ClientMessage.SendQuickChat -> handleQuickChatLocked(session, msg, pending)
            }
        }
        dispatchMessages(pending)
        pendingStats?.let { persistStatsAndRefreshElos(it) }
    }

    private fun handleAuthLocked(
        session: ClientSession,
        profile: com.example.burracoonline.shared.protocol.PlayerProfile,
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ) {
        val playerId = profile.playerId
        session.playerId = playerId
        session.nickname = profile.nickname
        session.provider = profile.provider
        session.elo = profile.elo
        session.avatarUrl = profile.avatarUrl
        session.gamesPlayed = profile.gamesPlayed
        sessionByPlayerId[playerId] = session

        pending.add(
            session.ws to ServerMessage.Authenticated(
                playerId = playerId,
                nickname = profile.nickname,
                elo = profile.elo,
                provider = profile.provider,
                avatarUrl = profile.avatarUrl
            )
        )
        pending.add(session.ws to ServerMessage.OpenTablesUpdated(buildOpenTablesLocked()))
        pending.add(session.ws to ServerMessage.ServerResourcesUpdated(computeResourcesLocked()))

        // Restore active room/game if reconnecting
        val roomCode = playerRoomCode[playerId]
        val room = roomCode?.let { rooms[it] }
        if (room != null) {
            val seat = room.seats.firstOrNull { it.playerId == playerId }
            if (seat != null) {
                seat.connected = true
                seat.name = profile.nickname
                seat.elo = profile.elo
                seat.avatarUrl = profile.avatarUrl
                seat.gamesPlayed = profile.gamesPlayed
                room.disconnectedSinceMs.remove(playerId)
                room.gameState?.let { gs ->
                    room.gameState = gs.copy(
                        players = gs.players.map {
                            if (it.playerId == playerId) {
                                it.copy(connected = true, name = profile.nickname, elo = profile.elo, avatarUrl = profile.avatarUrl)
                            } else it
                        }
                    )
                }
                queueRoomBroadcastLocked(room, pending)
                if (room.gameState != null) {
                    queueGameStateBroadcastLocked(room, pending)
                }
            }
        }
    }

    private fun handleCreateRoomLocked(
        session: ClientSession,
        msg: ClientMessage.CreateRoom,
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ) {
        val playerId = requireAuthedLocked(session, pending) ?: return
        val resources = computeResourcesLocked()
        if (resources.level == CapacityLevel.FULL) {
            pending.add(session.ws to ServerMessage.ErrorMessage(resources.warningMessage ?: "Limite massimo tavoli raggiunto"))
            pending.add(session.ws to ServerMessage.ServerResourcesUpdated(resources))
            return
        }
        removeFromQueuesLocked(playerId, pending)
        leaveCurrentRoomLocked(playerId, pending)

        val code = generateRoomCodeLocked()
        val seats = (0 until msg.mode.playerCount).map { idx ->
            RoomSeat(seatIndex = idx)
        }.toMutableList()
        seats[0].apply {
            this.playerId = playerId
            this.name = session.nickname
            this.connected = true
            this.elo = session.elo
            this.avatarUrl = session.avatarUrl
            this.gamesPlayed = session.gamesPlayed
        }

        val cleanTableName = msg.tableName.trim().take(28).ifEmpty { "Tavolo di ${session.nickname}" }
        val room = ManagedRoom(
            roomCode = code,
            tableName = cleanTableName,
            isPublic = msg.isPublic,
            mode = msg.mode,
            targetScore = msg.targetScore.coerceIn(300, 3005),
            hostPlayerId = playerId,
            seats = seats,
            showAllDiscards = msg.showAllDiscards
        )
        rooms[code] = room
        playerRoomCode[playerId] = code
        queueRoomBroadcastLocked(room, pending)
        queueOpenTablesBroadcastLocked(pending)
        queueResourcesBroadcastLocked(pending)
    }

    private fun handleJoinRoomLocked(
        session: ClientSession,
        msg: ClientMessage.JoinRoom,
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ) {
        val playerId = requireAuthedLocked(session, pending) ?: return
        val code = msg.roomCode.trim().uppercase()
        val room = rooms[code]
        if (room == null) {
            pending.add(session.ws to ServerMessage.ErrorMessage("Stanza $code non trovata"))
            return
        }

        removeFromQueuesLocked(playerId, pending)

        // Already inside this room (reconnect)
        val existingSeat = room.seats.firstOrNull { it.playerId == playerId }
        if (existingSeat != null) {
            existingSeat.connected = true
            existingSeat.name = session.nickname
            room.disconnectedSinceMs.remove(playerId)
            queueRoomBroadcastLocked(room, pending)
            if (room.gameState != null) {
                queueGameStateBroadcastLocked(room, pending)
            }
            return
        }

        if (room.gameState != null) {
            pending.add(session.ws to ServerMessage.ErrorMessage("La partita nella stanza $code è già iniziata"))
            return
        }

        val openSeat = room.seats.firstOrNull { it.playerId == null }
        if (openSeat == null) {
            pending.add(session.ws to ServerMessage.ErrorMessage("La stanza $code è già piena"))
            return
        }

        leaveCurrentRoomLocked(playerId, pending)
        openSeat.playerId = playerId
        openSeat.name = session.nickname
        openSeat.isBot = false
        openSeat.connected = true
        openSeat.elo = session.elo
        openSeat.avatarUrl = session.avatarUrl
        openSeat.gamesPlayed = session.gamesPlayed
        playerRoomCode[playerId] = code
        queueRoomBroadcastLocked(room, pending)
        queueOpenTablesBroadcastLocked(pending)
    }

    private fun handleLeaveRoomLocked(
        session: ClientSession,
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ) {
        val playerId = session.playerId ?: return
        leaveCurrentRoomLocked(playerId, pending)
        pending.add(session.ws to ServerMessage.RoomLeft)
    }

    private fun leaveCurrentRoomLocked(
        playerId: String,
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ) {
        val code = playerRoomCode.remove(playerId) ?: return
        val room = rooms[code] ?: return
        val seat = room.seats.firstOrNull { it.playerId == playerId } ?: return

        if (room.gameState == null) {
            seat.playerId = null
            seat.name = null
            seat.connected = false
            seat.isBot = false
            if (room.hostPlayerId == playerId) {
                room.hostPlayerId = room.seats.firstOrNull { it.playerId != null && !it.isBot }?.playerId ?: ""
            }
            if (room.seats.none { it.playerId != null && !it.isBot }) {
                room.tickJob?.cancel()
                rooms.remove(code)
            } else {
                queueRoomBroadcastLocked(room, pending)
            }
            queueOpenTablesBroadcastLocked(pending)
            queueResourcesBroadcastLocked(pending)
        } else {
            // Convert leaving human into a Bot so remaining players can finish
            seat.isBot = true
            seat.connected = true
            seat.name = "${seat.name ?: "Bot"} (Bot)"
            room.gameState = room.gameState?.let { gs ->
                gs.copy(
                    players = gs.players.map {
                        if (it.playerId == playerId) it.copy(isBot = true, connected = true, name = seat.name!!) else it
                    }
                )
            }
            if (room.seats.none { !it.isBot && it.connected }) {
                room.tickJob?.cancel()
                rooms.remove(code)
            } else {
                queueRoomBroadcastLocked(room, pending)
                queueGameStateBroadcastLocked(room, pending)
            }
        }
    }

    private fun handleSwapSeatLocked(
        session: ClientSession,
        msg: ClientMessage.SwapSeat,
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ) {
        val playerId = requireAuthedLocked(session, pending) ?: return
        val room = playerRoomCode[playerId]?.let { rooms[it] } ?: return
        if (room.gameState != null) {
            pending.add(session.ws to ServerMessage.ErrorMessage("Non puoi cambiare posto a partita iniziata"))
            return
        }
        val fromSeat = room.seats.firstOrNull { it.playerId == playerId } ?: return
        val toSeat = room.seats.firstOrNull { it.seatIndex == msg.targetSeatIndex } ?: return
        if (fromSeat.seatIndex == toSeat.seatIndex) return

        val tmpPlayerId = toSeat.playerId
        val tmpName = toSeat.name
        val tmpBot = toSeat.isBot
        val tmpConn = toSeat.connected
        val tmpElo = toSeat.elo
        val tmpAvatar = toSeat.avatarUrl
        val tmpGames = toSeat.gamesPlayed

        toSeat.playerId = fromSeat.playerId
        toSeat.name = fromSeat.name
        toSeat.isBot = fromSeat.isBot
        toSeat.connected = fromSeat.connected
        toSeat.elo = fromSeat.elo
        toSeat.avatarUrl = fromSeat.avatarUrl
        toSeat.gamesPlayed = fromSeat.gamesPlayed

        fromSeat.playerId = tmpPlayerId
        fromSeat.name = tmpName
        fromSeat.isBot = tmpBot
        fromSeat.connected = tmpConn
        fromSeat.elo = tmpElo
        fromSeat.avatarUrl = tmpAvatar
        fromSeat.gamesPlayed = tmpGames

        queueRoomBroadcastLocked(room, pending)
    }

    private fun handleStartRoomLocked(
        session: ClientSession,
        fillWithBots: Boolean,
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ) {
        val playerId = requireAuthedLocked(session, pending) ?: return
        val room = playerRoomCode[playerId]?.let { rooms[it] } ?: return
        if (room.hostPlayerId != playerId) {
            pending.add(session.ws to ServerMessage.ErrorMessage("Solo l'host può avviare la partita"))
            return
        }
        if (room.gameState != null) return

        val botNames = listOf("Bot Marco", "Bot Giulia", "Bot Luca", "Bot Sofia")
        var botIdx = 0
        if (fillWithBots) {
            for (seat in room.seats) {
                if (seat.playerId == null) {
                    seat.playerId = "bot_${room.roomCode}_${seat.seatIndex}"
                    seat.name = botNames[botIdx % botNames.size]
                    seat.isBot = true
                    seat.connected = true
                    seat.elo = EloCalculator.BOT_ELO
                    seat.avatarUrl = null
                    seat.gamesPlayed = 0
                    botIdx++
                }
            }
        } else if (room.seats.any { it.playerId == null }) {
            pending.add(session.ws to ServerMessage.ErrorMessage("Attendi tutti i giocatori o premi 'Riempi con Bot'"))
            return
        }

        startRoomGameLocked(room, pending)
    }

    private fun handleJoinMatchmakingLocked(
        session: ClientSession,
        msg: ClientMessage.JoinMatchmaking,
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ) {
        val playerId = requireAuthedLocked(session, pending) ?: return
        leaveCurrentRoomLocked(playerId, pending)
        removeFromQueuesLocked(playerId, pending)

        val queue = matchmakingQueues.getValue(msg.mode)
        queue.add(
            QueuedPlayer(
                playerId = playerId,
                nickname = session.nickname,
                targetScore = msg.targetScore,
                elo = session.elo,
                avatarUrl = session.avatarUrl,
                gamesPlayed = session.gamesPlayed,
                showAllDiscards = msg.showAllDiscards
            )
        )

        if (queue.size >= msg.mode.playerCount) {
            val resources = computeResourcesLocked()
            if (resources.level == CapacityLevel.FULL) {
                queue.removeAll { it.playerId == playerId }
                pending.add(
                    session.ws to ServerMessage.ErrorMessage(
                        "Server pieno: impossibile avviare un nuovo tavolo ora. Siediti a un tavolo aperto o riprova tra poco!"
                    )
                )
                pending.add(session.ws to ServerMessage.RoomLeft)
                pending.add(session.ws to ServerMessage.ServerResourcesUpdated(resources))
                return
            }
            val matched = (0 until msg.mode.playerCount).map { queue.removeAt(0) }
            val code = generateRoomCodeLocked()
            val seats = matched.mapIndexed { idx, qp ->
                RoomSeat(
                    seatIndex = idx,
                    playerId = qp.playerId,
                    name = qp.nickname,
                    isBot = false,
                    connected = sessionByPlayerId.containsKey(qp.playerId),
                    elo = qp.elo,
                    avatarUrl = qp.avatarUrl,
                    gamesPlayed = qp.gamesPlayed
                )
            }.toMutableList()
            val room = ManagedRoom(
                roomCode = code,
                tableName = "Partita Veloce",
                isPublic = false,
                mode = msg.mode,
                targetScore = matched.first().targetScore.coerceIn(300, 3005),
                hostPlayerId = matched.first().playerId,
                seats = seats,
                showAllDiscards = matched.first().showAllDiscards
            )
            rooms[code] = room
            matched.forEach { playerRoomCode[it.playerId] = code }
            startRoomGameLocked(room, pending)
            queueResourcesBroadcastLocked(pending)
        } else {
            notifyQueueStatusLocked(msg.mode, pending)
        }
    }

    private fun handleGameActionLocked(
        session: ClientSession,
        msg: ClientMessage.PerformAction,
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ): PendingStatsRecord? {
        val playerId = requireAuthedLocked(session, pending) ?: return null
        val room = playerRoomCode[playerId]?.let { rooms[it] } ?: return null
        val gs = room.gameState ?: run {
            pending.add(session.ws to ServerMessage.ErrorMessage("La partita non è ancora iniziata"))
            return null
        }

        val prevPlayerId = gs.currentPlayer.playerId
        return when (val result = BurracoEngine.applyAction(gs, playerId, msg.action)) {
            is EngineResult.Error -> {
                pending.add(session.ws to ServerMessage.ErrorMessage(result.message))
                null
            }
            is EngineResult.Success -> {
                room.gameState = result.state
                if (result.state.currentPlayer.playerId != prevPlayerId) {
                    room.turnRemainingSeconds = turnTimeoutSeconds
                }
                queueGameStateBroadcastLocked(room, pending)
                captureOutcomeStatsIfNeededLocked(room, result.state)
            }
        }
    }

    private fun handleNextRoundLocked(
        session: ClientSession,
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ) {
        val playerId = requireAuthedLocked(session, pending) ?: return
        val room = playerRoomCode[playerId]?.let { rooms[it] } ?: return
        val gs = room.gameState ?: return

        when (val result = BurracoEngine.startNextRound(gs)) {
            is EngineResult.Error -> pending.add(session.ws to ServerMessage.ErrorMessage(result.message))
            is EngineResult.Success -> {
                room.gameState = result.state
                room.turnRemainingSeconds = turnTimeoutSeconds
                queueGameStateBroadcastLocked(room, pending)
            }
        }
    }

    private fun handleQuickChatLocked(
        session: ClientSession,
        msg: ClientMessage.SendQuickChat,
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ) {
        val playerId = session.playerId ?: return
        val room = playerRoomCode[playerId]?.let { rooms[it] } ?: return
        val text = msg.message.trim().take(80)
        if (text.isEmpty()) return
        val event = ServerMessage.QuickChatReceived(senderName = session.nickname, message = text)
        for (seat in room.seats) {
            if (!seat.isBot) {
                seat.playerId?.let { sessionByPlayerId[it]?.ws }?.let { ws ->
                    pending.add(ws to event)
                }
            }
        }
    }

    private fun startRoomGameLocked(
        room: ManagedRoom,
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ) {
        val playerSeats = room.seats.map { seat ->
            PlayerSeat(
                playerId = seat.playerId!!,
                name = seat.name ?: "Giocatore ${seat.seatIndex + 1}",
                seatIndex = seat.seatIndex,
                teamId = "tmp_${seat.seatIndex}",
                isBot = seat.isBot,
                connected = seat.connected,
                elo = seat.elo,
                avatarUrl = seat.avatarUrl
            )
        }
        room.lastRecordedRound = 0
        room.matchRecorded = false
        room.gameState = BurracoEngine.startMatch(
            matchId = room.roomCode,
            mode = room.mode,
            players = playerSeats,
            targetScore = room.targetScore,
            showAllDiscards = room.showAllDiscards
        )
        room.turnRemainingSeconds = turnTimeoutSeconds

        queueRoomBroadcastLocked(room, pending)
        queueGameStateBroadcastLocked(room, pending)
        queueOpenTablesBroadcastLocked(pending)

        room.tickJob?.cancel()
        room.tickJob = scope.launch { runRoomLoop(room.roomCode) }
    }

    private suspend fun runRoomLoop(roomCode: String) {
        while (scope.isActive) {
            delay(1000L)
            val pending = mutableListOf<Pair<DefaultWebSocketSession, ServerMessage>>()
            var botActionNeeded = false

            mutex.withLock {
                val room = rooms[roomCode] ?: return
                val gs = room.gameState ?: return
                if (gs.phase == TurnPhase.ROUND_OVER || gs.phase == TurnPhase.MATCH_OVER) {
                    return@withLock
                }

                val current = gs.currentPlayer
                val disconnectedSince = room.disconnectedSinceMs[current.playerId]
                val graceExpired = disconnectedSince != null &&
                    (System.currentTimeMillis() - disconnectedSince) >= disconnectedGraceSeconds * 1000L

                if (current.isBot || graceExpired) {
                    botActionNeeded = true
                } else {
                    room.turnRemainingSeconds = (room.turnRemainingSeconds - 1).coerceAtLeast(0)
                    if (room.turnRemainingSeconds == 0) {
                        botActionNeeded = true
                    } else if (room.turnRemainingSeconds % 5 == 0 || room.turnRemainingSeconds <= 10) {
                        queueGameStateBroadcastLocked(room, pending)
                    }
                }
            }

            dispatchMessages(pending)

            if (botActionNeeded) {
                delay(botActionDelayMs.coerceAtMost(900L))
                val botPending = mutableListOf<Pair<DefaultWebSocketSession, ServerMessage>>()
                var botPendingStats: PendingStatsRecord? = null
                mutex.withLock {
                    val room = rooms[roomCode] ?: return
                    val gs = room.gameState ?: return
                    if (gs.phase == TurnPhase.ROUND_OVER || gs.phase == TurnPhase.MATCH_OVER) return@withLock

                    val current = gs.currentPlayer
                    val prevId = current.playerId
                    val action = BurracoBot.chooseNextAction(gs, current.playerId)
                    when (val res = BurracoEngine.applyAction(gs, current.playerId, action)) {
                        is EngineResult.Success -> {
                            room.gameState = res.state
                            if (res.state.currentPlayer.playerId != prevId) {
                                room.turnRemainingSeconds = turnTimeoutSeconds
                            }
                            queueGameStateBroadcastLocked(room, botPending)
                            botPendingStats = captureOutcomeStatsIfNeededLocked(room, res.state)
                        }
                        is EngineResult.Error -> {
                            // Safety fallback: force next turn if bot ever encounters an unexpected state
                            room.turnRemainingSeconds = turnTimeoutSeconds
                        }
                    }
                }
                dispatchMessages(botPending)
                botPendingStats?.let { persistStatsAndRefreshElos(it) }
            }
        }
    }

    private fun removeFromQueuesLocked(
        playerId: String,
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ) {
        for ((mode, queue) in matchmakingQueues) {
            val removed = queue.removeAll { it.playerId == playerId }
            if (removed) {
                notifyQueueStatusLocked(mode, pending)
            }
        }
    }

    private fun notifyQueueStatusLocked(
        mode: GameMode,
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ) {
        val queue = matchmakingQueues.getValue(mode)
        val status = ServerMessage.MatchmakingStatus(
            mode = mode,
            waitingCount = queue.size,
            neededCount = mode.playerCount
        )
        for (qp in queue) {
            sessionByPlayerId[qp.playerId]?.ws?.let { ws ->
                pending.add(ws to status)
            }
        }
    }

    private fun buildOpenTablesLocked(): List<OpenTableInfo> =
        rooms.values
            .filter { it.isPublic && it.gameState == null && it.seats.any { s -> s.playerId == null } }
            .sortedByDescending { it.seats.count { s -> s.playerId != null } }
            .map { it.toTableInfo() }

    private fun queueOpenTablesBroadcastLocked(
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ) {
        val msg = ServerMessage.OpenTablesUpdated(buildOpenTablesLocked())
        for (session in sessionsBySessionId.values) {
            pending.add(session.ws to msg)
        }
    }

    private fun captureOutcomeStatsIfNeededLocked(
        room: ManagedRoom,
        gs: BurracoGameState
    ): PendingStatsRecord? {
        if (gs.phase != TurnPhase.ROUND_OVER && gs.phase != TurnPhase.MATCH_OVER) return null

        val roundBurracos = mutableListOf<RoundBurracoRecord>()
        if (room.lastRecordedRound < gs.roundNumber) {
            room.lastRecordedRound = gs.roundNumber
            for (seat in room.seats) {
                if (seat.isBot) continue
                val pid = seat.playerId ?: continue
                val team = gs.players.firstOrNull { it.playerId == pid }?.let { p ->
                    gs.teams.firstOrNull { it.teamId == p.teamId }
                } ?: continue
                val clean = team.melds.count { it.burracoType == BurracoType.CLEAN }
                val semi = team.melds.count { it.burracoType == BurracoType.SEMI_CLEAN }
                val dirty = team.melds.count { it.burracoType == BurracoType.DIRTY }
                if (clean > 0 || semi > 0 || dirty > 0) {
                    roundBurracos.add(RoundBurracoRecord(pid, clean, semi, dirty))
                }
            }
        }

        val matchDeltas = mutableListOf<MatchDeltaRecord>()
        if (gs.phase == TurnPhase.MATCH_OVER && !room.matchRecorded) {
            room.matchRecorded = true
            val seatById = room.seats.mapNotNull { s -> s.playerId?.let { it to s } }.toMap()
            val teamByPlayer = gs.players.associate { it.playerId to it.teamId }
            val teamScores = gs.teams.associate { it.teamId to it.matchScore }
            val finalScores = gs.players.associate { seat ->
                val score = if (gs.mode == GameMode.THREE_PLAYERS) {
                    gs.individualScores[seat.playerId] ?: 0
                } else {
                    teamScores[seat.teamId] ?: 0
                }
                seat.playerId to score
            }
            val currentElos = gs.players.associate { it.playerId to (seatById[it.playerId]?.elo ?: EloCalculator.INITIAL_ELO) }
            val gamesByPlayer = gs.players.associate { it.playerId to (seatById[it.playerId]?.gamesPlayed ?: 0) }
            val isBotByPlayer = gs.players.associate { it.playerId to it.isBot }

            val deltas = EloCalculator.calculateMatchDeltas(
                mode = gs.mode,
                finalScoresByPlayer = finalScores,
                teamByPlayer = teamByPlayer,
                teamScores = teamScores,
                currentElos = currentElos,
                gamesPlayedByPlayer = gamesByPlayer,
                isBotByPlayer = isBotByPlayer
            )
            val now = System.currentTimeMillis()
            for ((pid, outcome) in deltas) {
                val (won, delta) = outcome
                val oldElo = currentElos[pid] ?: EloCalculator.INITIAL_ELO
                val newElo = (oldElo + delta).coerceAtLeast(EloCalculator.MIN_ELO)
                val myScore = finalScores[pid] ?: 0
                val myTeamId = teamByPlayer[pid]
                val oppSummary = if (gs.mode == GameMode.THREE_PLAYERS) {
                    gs.players.filter { it.playerId != pid }.joinToString(", ") { it.name }
                } else {
                    gs.players.filter { it.teamId != myTeamId }.joinToString(" & ") { it.name }
                }.take(40)
                matchDeltas.add(
                    MatchDeltaRecord(
                        playerId = pid,
                        entry = MatchHistoryEntry(
                            matchId = "${room.roomCode}_r${gs.roundNumber}",
                            mode = gs.mode,
                            won = won,
                            score = myScore,
                            eloDelta = newElo - oldElo,
                            eloAfter = newElo,
                            opponentSummary = oppSummary.ifEmpty { "Avversari" },
                            timestampMs = now
                        ),
                        pointsScored = myScore.coerceAtLeast(0)
                    )
                )
            }
        }

        return if (roundBurracos.isEmpty() && matchDeltas.isEmpty()) null
        else PendingStatsRecord(room.roomCode, roundBurracos, matchDeltas)
    }

    private suspend fun persistStatsAndRefreshElos(record: PendingStatsRecord) {
        for (rb in record.roundBurracos) {
            runCatching {
                playerRepository.recordRoundBurracos(rb.playerId, rb.clean, rb.semiClean, rb.dirty)
            }
        }
        val updatedProfiles = record.matchDeltas.mapNotNull { md ->
            runCatching {
                playerRepository.recordMatchResult(md.playerId, md.entry, md.pointsScored)
            }.getOrNull()
        }
        if (updatedProfiles.isNotEmpty()) {
            val pending = mutableListOf<Pair<DefaultWebSocketSession, ServerMessage>>()
            mutex.withLock {
                val room = rooms[record.roomCode]
                for (profile in updatedProfiles) {
                    sessionByPlayerId[profile.playerId]?.let { session ->
                        session.elo = profile.elo
                        session.gamesPlayed = profile.gamesPlayed
                        pending.add(
                            session.ws to ServerMessage.Authenticated(
                                playerId = profile.playerId,
                                nickname = profile.nickname,
                                elo = profile.elo,
                                provider = profile.provider,
                                avatarUrl = profile.avatarUrl
                            )
                        )
                    }
                    room?.seats?.firstOrNull { it.playerId == profile.playerId }?.let { seat ->
                        seat.elo = profile.elo
                        seat.gamesPlayed = profile.gamesPlayed
                    }
                    room?.gameState?.let { gs ->
                        room.gameState = gs.copy(
                            players = gs.players.map {
                                if (it.playerId == profile.playerId) it.copy(elo = profile.elo) else it
                            }
                        )
                    }
                }
            }
            dispatchMessages(pending)
        }
    }

    private fun queueRoomBroadcastLocked(
        room: ManagedRoom,
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ) {
        val snapshot = RoomSnapshot(
            roomCode = room.roomCode,
            tableName = room.tableName,
            isPublic = room.isPublic,
            mode = room.mode,
            targetScore = room.targetScore,
            hostPlayerId = room.hostPlayerId,
            seats = room.seats.map { seat ->
                val teamLabel = when (room.mode) {
                    GameMode.ONE_VS_ONE -> if (seat.seatIndex == 0) "Giocatore 1" else "Giocatore 2"
                    GameMode.TWO_VS_TWO -> if (seat.seatIndex % 2 == 0) "Squadra A" else "Squadra B"
                    GameMode.THREE_PLAYERS -> "FIBUR 18+11"
                }
                RoomSeatInfo(
                    seatIndex = seat.seatIndex,
                    playerId = seat.playerId,
                    name = seat.name,
                    teamLabel = teamLabel,
                    isBot = seat.isBot,
                    connected = seat.connected,
                    elo = seat.elo,
                    avatarUrl = seat.avatarUrl
                )
            },
            gameStarted = room.gameState != null,
            showAllDiscards = room.showAllDiscards
        )
        val msg = ServerMessage.RoomUpdated(snapshot)
        for (seat in room.seats) {
            if (!seat.isBot) {
                seat.playerId?.let { sessionByPlayerId[it]?.ws }?.let { ws ->
                    pending.add(ws to msg)
                }
            }
        }
    }

    private fun queueGameStateBroadcastLocked(
        room: ManagedRoom,
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ) {
        val gs = room.gameState ?: return
        for (seat in room.seats) {
            if (!seat.isBot) {
                val playerId = seat.playerId ?: continue
                val ws = sessionByPlayerId[playerId]?.ws ?: continue
                val view = gs.toClientView(playerId, turnSecondsRemaining = room.turnRemainingSeconds)
                pending.add(ws to ServerMessage.GameStateUpdated(view))
            }
        }
    }

    private fun requireAuthedLocked(
        session: ClientSession,
        pending: MutableList<Pair<DefaultWebSocketSession, ServerMessage>>
    ): String? {
        val id = session.playerId
        if (id == null) {
            pending.add(session.ws to ServerMessage.ErrorMessage("Autenticazione richiesta"))
        }
        return id
    }

    private fun generateRoomCodeLocked(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        while (true) {
            val code = buildString {
                repeat(6) { append(chars[Random.nextInt(chars.length)]) }
            }
            if (!rooms.containsKey(code)) return code
        }
    }

    private suspend fun dispatchMessages(messages: List<Pair<DefaultWebSocketSession, ServerMessage>>) {
        for ((ws, msg) in messages) {
            sendSafe(ws, msg)
        }
    }

    private suspend fun sendSafe(ws: DefaultWebSocketSession, msg: ServerMessage) {
        runCatching {
            ws.send(Frame.Text(BurracoJson.encodeToString(msg)))
        }
    }
}
