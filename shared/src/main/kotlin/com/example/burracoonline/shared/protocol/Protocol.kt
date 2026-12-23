package com.example.burracoonline.shared.protocol

import com.example.burracoonline.shared.engine.GameAction
import com.example.burracoonline.shared.model.ClientGameState
import com.example.burracoonline.shared.model.GameMode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val BurracoJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    classDiscriminator = "type"
}

@Serializable
data class RoomSeatInfo(
    val seatIndex: Int,
    val playerId: String?,
    val name: String?,
    val teamLabel: String,
    val isBot: Boolean = false,
    val connected: Boolean = false,
    val elo: Int = 1200,
    val avatarUrl: String? = null
)

@Serializable
data class OpenTableInfo(
    val roomCode: String,
    val tableName: String,
    val hostName: String,
    val mode: GameMode,
    val targetScore: Int,
    val seatedCount: Int,
    val maxPlayers: Int,
    val hostElo: Int = 1200,
    val hostAvatarUrl: String? = null,
    val showAllDiscards: Boolean = false
)

@Serializable
data class RoomSnapshot(
    val roomCode: String,
    val tableName: String = "",
    val isPublic: Boolean = true,
    val mode: GameMode,
    val targetScore: Int,
    val hostPlayerId: String,
    val seats: List<RoomSeatInfo>,
    val gameStarted: Boolean = false,
    val showAllDiscards: Boolean = false
)

@Serializable
sealed class ClientMessage {
    @Serializable
    @SerialName("auth")
    data class Authenticate(
        val nickname: String,
        val existingPlayerId: String? = null
    ) : ClientMessage()

    @Serializable
    @SerialName("create_room")
    data class CreateRoom(
        val mode: GameMode,
        val targetScore: Int = 1005,
        val isPublic: Boolean = true,
        val tableName: String = "",
        val showAllDiscards: Boolean = false
    ) : ClientMessage()

    @Serializable
    @SerialName("list_open_tables")
    data object ListOpenTables : ClientMessage()

    @Serializable
    @SerialName("join_room")
    data class JoinRoom(
        val roomCode: String
    ) : ClientMessage()

    @Serializable
    @SerialName("leave_room")
    data object LeaveRoom : ClientMessage()

    @Serializable
    @SerialName("swap_seat")
    data class SwapSeat(
        val targetSeatIndex: Int
    ) : ClientMessage()

    @Serializable
    @SerialName("start_room")
    data object StartRoomGame : ClientMessage()

    @Serializable
    @SerialName("fill_bots_and_start")
    data object FillWithBotsAndStart : ClientMessage()

    @Serializable
    @SerialName("join_matchmaking")
    data class JoinMatchmaking(
        val mode: GameMode,
        val targetScore: Int = 1005,
        val showAllDiscards: Boolean = false
    ) : ClientMessage()

    @Serializable
    @SerialName("leave_matchmaking")
    data object LeaveMatchmaking : ClientMessage()

    @Serializable
    @SerialName("game_action")
    data class PerformAction(
        val action: GameAction
    ) : ClientMessage()

    @Serializable
    @SerialName("next_round")
    data object RequestNextRound : ClientMessage()

    @Serializable
    @SerialName("quick_chat")
    data class SendQuickChat(
        val message: String
    ) : ClientMessage()
}

@Serializable
sealed class ServerMessage {
    @Serializable
    @SerialName("auth_ok")
    data class Authenticated(
        val playerId: String,
        val nickname: String,
        val elo: Int = 1200,
        val provider: AuthProvider = AuthProvider.GUEST,
        val avatarUrl: String? = null
    ) : ServerMessage()

    @Serializable
    @SerialName("matchmaking_status")
    data class MatchmakingStatus(
        val mode: GameMode,
        val waitingCount: Int,
        val neededCount: Int
    ) : ServerMessage()

    @Serializable
    @SerialName("room_updated")
    data class RoomUpdated(
        val room: RoomSnapshot
    ) : ServerMessage()

    @Serializable
    @SerialName("open_tables")
    data class OpenTablesUpdated(
        val tables: List<OpenTableInfo>
    ) : ServerMessage()

    @Serializable
    @SerialName("server_resources")
    data class ServerResourcesUpdated(
        val resources: ServerResourcesStatus
    ) : ServerMessage()

    @Serializable
    @SerialName("room_left")
    data object RoomLeft : ServerMessage()

    @Serializable
    @SerialName("game_state")
    data class GameStateUpdated(
        val state: ClientGameState
    ) : ServerMessage()

    @Serializable
    @SerialName("quick_chat")
    data class QuickChatReceived(
        val senderName: String,
        val message: String
    ) : ServerMessage()

    @Serializable
    @SerialName("error")
    data class ErrorMessage(
        val message: String
    ) : ServerMessage()
}
