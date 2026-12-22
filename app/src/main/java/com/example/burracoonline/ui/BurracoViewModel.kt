package com.example.burracoonline.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.burracoonline.network.BurracoWebSocketClient
import com.example.burracoonline.network.ConnectionStatus
import com.example.burracoonline.shared.bot.BurracoBot
import com.example.burracoonline.shared.engine.BurracoEngine
import com.example.burracoonline.shared.engine.EngineResult
import com.example.burracoonline.shared.engine.GameAction
import com.example.burracoonline.shared.engine.MeldValidator
import com.example.burracoonline.shared.model.BurracoGameState
import com.example.burracoonline.shared.model.Card
import com.example.burracoonline.shared.model.ClientGameState
import com.example.burracoonline.shared.model.GameMode
import com.example.burracoonline.shared.model.PlayerSeat
import com.example.burracoonline.shared.model.TurnPhase
import com.example.burracoonline.shared.protocol.ClientMessage
import com.example.burracoonline.shared.protocol.RoomSnapshot
import com.example.burracoonline.shared.protocol.ServerMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AppScreen {
    HOME,
    MATCHMAKING,
    ROOM_LOBBY,
    GAME_TABLE
}

enum class HandSortMode(val label: String) {
    BY_SUIT("Seme"),
    BY_RANK("Valore")
}

data class MatchmakingInfo(
    val mode: GameMode,
    val waitingCount: Int,
    val neededCount: Int
)

data class ChatItem(
    val id: Long,
    val senderName: String,
    val message: String
)

data class BurracoUiState(
    val screen: AppScreen = AppScreen.HOME,
    val isOfflineMode: Boolean = false,
    val nickname: String = "Giocatore",
    val serverUrl: String = "ws://10.0.2.2:8080/ws",
    val selectedMode: GameMode = GameMode.ONE_VS_ONE,
    val selectedTargetScore: Int = 1005,
    val joinCodeInput: String = "",
    val connectionStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val playerId: String? = null,
    val matchmakingInfo: MatchmakingInfo? = null,
    val roomSnapshot: RoomSnapshot? = null,
    val gameState: ClientGameState? = null,
    val selectedCardIds: Set<Int> = emptySet(),
    val sortMode: HandSortMode = HandSortMode.BY_SUIT,
    val toastMessage: String? = null,
    val quickChatMessages: List<ChatItem> = emptyList()
) {
    val sortedHand: List<Card>
        get() {
            val hand = gameState?.myHand.orEmpty()
            return when (sortMode) {
                HandSortMode.BY_SUIT -> hand.sortedWith(
                    compareBy(
                        { it.isJoker },
                        { it.suit?.ordinal ?: 99 },
                        { it.rank.order },
                        { it.id }
                    )
                )
                HandSortMode.BY_RANK -> hand.sortedWith(
                    compareBy(
                        { it.isJoker },
                        { it.rank.order },
                        { it.suit?.ordinal ?: 99 },
                        { it.id }
                    )
                )
            }
        }

    val selectedCards: List<Card>
        get() = gameState?.myHand.orEmpty().filter { it.id in selectedCardIds }

    val canPlaySelectedAsMeld: Boolean
        get() = gameState?.isMyTurn == true &&
            gameState.phase == TurnPhase.PLAYING &&
            selectedCards.size >= 3 &&
            MeldValidator.validate(selectedCards) != null

    val canDiscardSelected: Boolean
        get() = gameState?.isMyTurn == true &&
            gameState.phase == TurnPhase.PLAYING &&
            selectedCards.size == 1
}

class BurracoViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences("burraco_prefs", Context.MODE_PRIVATE)
    private val wsClient = BurracoWebSocketClient()

    private val _uiState = MutableStateFlow(
        BurracoUiState(
            nickname = prefs.getString("nickname", "Giocatore") ?: "Giocatore",
            serverUrl = prefs.getString("server_url", "ws://10.0.2.2:8080/ws") ?: "ws://10.0.2.2:8080/ws",
            playerId = prefs.getString("player_id", null)
        )
    )
    val uiState: StateFlow<BurracoUiState> = _uiState.asStateFlow()

    private var offlineState: BurracoGameState? = null
    private var offlineBotJob: Job? = null
    private var toastJob: Job? = null
    private var chatSeq = 0L

    private val offlineHumanId = "local_human"

    init {
        viewModelScope.launch {
            wsClient.status.collect { status ->
                _uiState.update { it.copy(connectionStatus = status) }
            }
        }
        viewModelScope.launch {
            wsClient.errors.collect { err ->
                showToast(err)
            }
        }
        viewModelScope.launch {
            wsClient.messages.collect { msg ->
                handleServerMessage(msg)
            }
        }
    }

    private fun handleServerMessage(msg: ServerMessage) {
        when (msg) {
            is ServerMessage.Authenticated -> {
                prefs.edit().putString("player_id", msg.playerId).putString("nickname", msg.nickname).apply()
                _uiState.update { it.copy(playerId = msg.playerId, nickname = msg.nickname) }
            }
            is ServerMessage.MatchmakingStatus -> {
                _uiState.update {
                    it.copy(
                        screen = AppScreen.MATCHMAKING,
                        isOfflineMode = false,
                        matchmakingInfo = MatchmakingInfo(msg.mode, msg.waitingCount, msg.neededCount)
                    )
                }
            }
            is ServerMessage.RoomUpdated -> {
                _uiState.update { current ->
                    current.copy(
                        roomSnapshot = msg.room,
                        isOfflineMode = false,
                        matchmakingInfo = null,
                        screen = if (msg.room.gameStarted || current.screen == AppScreen.GAME_TABLE) {
                            AppScreen.GAME_TABLE
                        } else {
                            AppScreen.ROOM_LOBBY
                        }
                    )
                }
            }
            is ServerMessage.RoomLeft -> {
                _uiState.update {
                    it.copy(
                        screen = AppScreen.HOME,
                        matchmakingInfo = null,
                        roomSnapshot = null,
                        gameState = null,
                        selectedCardIds = emptySet()
                    )
                }
            }
            is ServerMessage.GameStateUpdated -> {
                val validIds = msg.state.myHand.map { it.id }.toSet()
                _uiState.update { current ->
                    current.copy(
                        screen = AppScreen.GAME_TABLE,
                        isOfflineMode = false,
                        matchmakingInfo = null,
                        gameState = msg.state,
                        selectedCardIds = current.selectedCardIds.intersect(validIds)
                    )
                }
            }
            is ServerMessage.QuickChatReceived -> {
                val item = ChatItem(++chatSeq, msg.senderName, msg.message)
                _uiState.update {
                    it.copy(quickChatMessages = (it.quickChatMessages + item).takeLast(12))
                }
                showToast("${msg.senderName}: ${msg.message}")
            }
            is ServerMessage.ErrorMessage -> {
                showToast(msg.message)
            }
        }
    }

    fun updateNickname(name: String) {
        val clean = name.take(18)
        prefs.edit().putString("nickname", clean).apply()
        _uiState.update { it.copy(nickname = clean) }
    }

    fun updateServerUrl(url: String) {
        prefs.edit().putString("server_url", url).apply()
        _uiState.update { it.copy(serverUrl = url) }
    }

    fun selectMode(mode: GameMode) {
        _uiState.update { it.copy(selectedMode = mode) }
    }

    fun selectTargetScore(score: Int) {
        _uiState.update { it.copy(selectedTargetScore = score) }
    }

    fun updateJoinCode(code: String) {
        _uiState.update { it.copy(joinCodeInput = code.uppercase().filter { ch -> ch.isLetterOrDigit() }.take(6)) }
    }

    fun toggleSortMode() {
        _uiState.update {
            it.copy(sortMode = if (it.sortMode == HandSortMode.BY_SUIT) HandSortMode.BY_RANK else HandSortMode.BY_SUIT)
        }
    }

    fun toggleCardSelection(cardId: Int) {
        _uiState.update { current ->
            val next = if (cardId in current.selectedCardIds) {
                current.selectedCardIds - cardId
            } else {
                current.selectedCardIds + cardId
            }
            current.copy(selectedCardIds = next)
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedCardIds = emptySet()) }
    }

    fun dismissToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    private fun showToast(message: String) {
        toastJob?.cancel()
        _uiState.update { it.copy(toastMessage = message) }
        toastJob = viewModelScope.launch {
            delay(3200L)
            _uiState.update { if (it.toastMessage == message) it.copy(toastMessage = null) else it }
        }
    }

    // --- Online Flow ---

    private fun connectAndRun(action: suspend () -> Unit) {
        val state = _uiState.value
        val nick = state.nickname.trim().ifEmpty { "Giocatore" }
        wsClient.connectAndAuthenticate(
            serverUrl = state.serverUrl,
            nickname = nick,
            existingPlayerId = state.playerId,
            onConnected = action
        )
    }

    fun startQuickMatchOnline() {
        val s = _uiState.value
        _uiState.update {
            it.copy(
                screen = AppScreen.MATCHMAKING,
                isOfflineMode = false,
                matchmakingInfo = MatchmakingInfo(s.selectedMode, 1, s.selectedMode.playerCount),
                quickChatMessages = emptyList()
            )
        }
        connectAndRun {
            wsClient.send(ClientMessage.JoinMatchmaking(s.selectedMode, s.selectedTargetScore))
        }
    }

    fun cancelMatchmaking() {
        wsClient.sendAsync(ClientMessage.LeaveMatchmaking)
        _uiState.update { it.copy(screen = AppScreen.HOME, matchmakingInfo = null) }
    }

    fun createPrivateRoom() {
        val s = _uiState.value
        _uiState.update { it.copy(quickChatMessages = emptyList()) }
        connectAndRun {
            wsClient.send(ClientMessage.CreateRoom(s.selectedMode, s.selectedTargetScore))
        }
    }

    fun joinPrivateRoom() {
        val code = _uiState.value.joinCodeInput.trim().uppercase()
        if (code.length < 4) {
            showToast("Inserisci un codice stanza valido")
            return
        }
        _uiState.update { it.copy(quickChatMessages = emptyList()) }
        connectAndRun {
            wsClient.send(ClientMessage.JoinRoom(code))
        }
    }

    fun swapSeat(seatIndex: Int) {
        wsClient.sendAsync(ClientMessage.SwapSeat(seatIndex))
    }

    fun startRoomGame() {
        wsClient.sendAsync(ClientMessage.StartRoomGame)
    }

    fun fillWithBotsAndStart() {
        wsClient.sendAsync(ClientMessage.FillWithBotsAndStart)
    }

    fun sendQuickChat(text: String) {
        if (_uiState.value.isOfflineMode) {
            val item = ChatItem(++chatSeq, _uiState.value.nickname.ifEmpty { "Tu" }, text)
            _uiState.update { it.copy(quickChatMessages = (it.quickChatMessages + item).takeLast(12)) }
            showToast(text)
        } else {
            wsClient.sendAsync(ClientMessage.SendQuickChat(text))
        }
    }

    // --- Offline Practice vs Bot ---

    fun startOfflinePractice() {
        val s = _uiState.value
        val mode = s.selectedMode
        val nick = s.nickname.trim().ifEmpty { "Tu" }
        val botNames = listOf("Bot Marco", "Bot Giulia", "Bot Luca")

        val seats = (0 until mode.playerCount).map { idx ->
            if (idx == 0) {
                PlayerSeat(offlineHumanId, nick, idx, "tmp_0", isBot = false, connected = true)
            } else {
                PlayerSeat("bot_$idx", botNames[(idx - 1) % botNames.size], idx, "tmp_$idx", isBot = true, connected = true)
            }
        }

        val initial = BurracoEngine.startMatch(
            matchId = "offline_${System.currentTimeMillis()}",
            mode = mode,
            players = seats,
            targetScore = s.selectedTargetScore
        )
        offlineState = initial
        _uiState.update {
            it.copy(
                screen = AppScreen.GAME_TABLE,
                isOfflineMode = true,
                roomSnapshot = null,
                matchmakingInfo = null,
                gameState = initial.toClientView(offlineHumanId),
                selectedCardIds = emptySet(),
                quickChatMessages = emptyList()
            )
        }
        scheduleOfflineBotsIfNeeded()
    }

    // --- Game Actions ---

    fun drawFromDeck() = dispatchAction(GameAction.DrawFromDeck)

    fun drawDiscardPile() = dispatchAction(GameAction.DrawDiscardPile)

    fun playSelectedAsMeld() {
        val ids = _uiState.value.selectedCards.map { it.id }
        if (ids.size < 3) {
            showToast("Seleziona almeno 3 carte per calare")
            return
        }
        dispatchAction(GameAction.PlayNewMeld(ids))
    }

    fun attachSelectedToMeld(meldId: String) {
        val ids = _uiState.value.selectedCards.map { it.id }
        if (ids.isEmpty()) {
            showToast("Seleziona prima le carte da attaccare")
            return
        }
        dispatchAction(GameAction.AddToMeld(meldId, ids))
    }

    fun discardSelected() {
        val ids = _uiState.value.selectedCards.map { it.id }
        if (ids.size != 1) {
            showToast("Seleziona esattamente 1 carta da scartare")
            return
        }
        dispatchAction(GameAction.Discard(ids.first()))
    }

    fun requestNextRound() {
        if (_uiState.value.isOfflineMode) {
            val current = offlineState ?: return
            when (val res = BurracoEngine.startNextRound(current)) {
                is EngineResult.Success -> {
                    offlineState = res.state
                    _uiState.update {
                        it.copy(gameState = res.state.toClientView(offlineHumanId), selectedCardIds = emptySet())
                    }
                    scheduleOfflineBotsIfNeeded()
                }
                is EngineResult.Error -> showToast(res.message)
            }
        } else {
            wsClient.sendAsync(ClientMessage.RequestNextRound)
        }
    }

    fun leaveGameOrLobby() {
        offlineBotJob?.cancel()
        offlineState = null
        if (!_uiState.value.isOfflineMode && wsClient.isConnected()) {
            wsClient.sendAsync(ClientMessage.LeaveRoom)
        }
        _uiState.update {
            it.copy(
                screen = AppScreen.HOME,
                isOfflineMode = false,
                matchmakingInfo = null,
                roomSnapshot = null,
                gameState = null,
                selectedCardIds = emptySet()
            )
        }
    }

    private fun dispatchAction(action: GameAction) {
        if (_uiState.value.isOfflineMode) {
            val current = offlineState ?: return
            when (val res = BurracoEngine.applyAction(current, offlineHumanId, action)) {
                is EngineResult.Error -> showToast(res.message)
                is EngineResult.Success -> {
                    offlineState = res.state
                    val validIds = res.state.handOf(offlineHumanId).map { it.id }.toSet()
                    _uiState.update {
                        it.copy(
                            gameState = res.state.toClientView(offlineHumanId),
                            selectedCardIds = it.selectedCardIds.intersect(validIds)
                        )
                    }
                    scheduleOfflineBotsIfNeeded()
                }
            }
        } else {
            wsClient.sendAsync(ClientMessage.PerformAction(action))
        }
    }

    private fun scheduleOfflineBotsIfNeeded() {
        offlineBotJob?.cancel()
        offlineBotJob = viewModelScope.launch {
            while (true) {
                val gs = offlineState ?: break
                if (gs.phase == TurnPhase.ROUND_OVER || gs.phase == TurnPhase.MATCH_OVER) break
                if (!gs.currentPlayer.isBot) break
                delay(750L)
                val action = BurracoBot.chooseNextAction(gs, gs.currentPlayer.playerId)
                when (val res = BurracoEngine.applyAction(gs, gs.currentPlayer.playerId, action)) {
                    is EngineResult.Success -> {
                        offlineState = res.state
                        _uiState.update {
                            it.copy(gameState = res.state.toClientView(offlineHumanId))
                        }
                    }
                    is EngineResult.Error -> break
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        offlineBotJob?.cancel()
        wsClient.close()
    }
}
