package com.example.burracoonline

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.burracoonline.ui.AppScreen
import com.example.burracoonline.ui.BurracoViewModel
import com.example.burracoonline.ui.screens.GameTableScreen
import com.example.burracoonline.ui.screens.HomeScreen
import com.example.burracoonline.ui.screens.MatchmakingScreen
import com.example.burracoonline.ui.screens.RoomLobbyScreen
import com.example.burracoonline.ui.theme.BurracoOnLineTheme
import com.example.burracoonline.ui.theme.FeltDark

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BurracoOnLineTheme {
                val viewModel: BurracoViewModel = viewModel()
                val uiState by viewModel.uiState.collectAsState()
                val snackbarHostState = remember { SnackbarHostState() }

                LaunchedEffect(uiState.toastMessage) {
                    val msg = uiState.toastMessage
                    if (msg != null) {
                        snackbarHostState.showSnackbar(msg)
                        viewModel.dismissToast()
                    }
                }

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = FeltDark,
                    snackbarHost = { SnackbarHost(snackbarHostState) }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        when (uiState.screen) {
                            AppScreen.HOME -> HomeScreen(
                                state = uiState,
                                onNicknameChange = viewModel::updateNickname,
                                onServerUrlChange = viewModel::updateServerUrl,
                                onModeSelect = viewModel::selectMode,
                                onTargetScoreSelect = viewModel::selectTargetScore,
                                onJoinCodeChange = viewModel::updateJoinCode,
                                onQuickMatch = viewModel::startQuickMatchOnline,
                                onCreateRoom = viewModel::createPrivateRoom,
                                onJoinRoom = viewModel::joinPrivateRoom,
                                onPlayOffline = viewModel::startOfflinePractice
                            )
                            AppScreen.MATCHMAKING -> MatchmakingScreen(
                                state = uiState,
                                onCancel = viewModel::cancelMatchmaking
                            )
                            AppScreen.ROOM_LOBBY -> RoomLobbyScreen(
                                state = uiState,
                                onSwapSeat = viewModel::swapSeat,
                                onStartGame = viewModel::startRoomGame,
                                onFillBotsAndStart = viewModel::fillWithBotsAndStart,
                                onLeave = viewModel::leaveGameOrLobby
                            )
                            AppScreen.GAME_TABLE -> GameTableScreen(
                                state = uiState,
                                onDrawDeck = viewModel::drawFromDeck,
                                onDrawDiscard = viewModel::drawDiscardPile,
                                onToggleCard = viewModel::toggleCardSelection,
                                onPlayMeld = viewModel::playSelectedAsMeld,
                                onAttachToMeld = viewModel::attachSelectedToMeld,
                                onDiscard = viewModel::discardSelected,
                                onClearSelection = viewModel::clearSelection,
                                onToggleSort = viewModel::toggleSortMode,
                                onSendQuickChat = viewModel::sendQuickChat,
                                onNextRound = viewModel::requestNextRound,
                                onExit = viewModel::leaveGameOrLobby
                            )
                        }
                    }
                }
            }
        }
    }
}
