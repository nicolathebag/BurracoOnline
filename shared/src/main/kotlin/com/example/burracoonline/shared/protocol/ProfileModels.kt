package com.example.burracoonline.shared.protocol

import com.example.burracoonline.shared.model.GameMode
import kotlinx.serialization.Serializable

@Serializable
enum class AuthProvider {
    GUEST,
    EMAIL,
    GOOGLE,
    FACEBOOK
}

@Serializable
data class PlayerProfile(
    val playerId: String,
    val nickname: String,
    val provider: AuthProvider = AuthProvider.GUEST,
    val providerUserId: String? = null,
    val email: String? = null,
    val avatarUrl: String? = null,
    val elo: Int = 1200,
    val peakElo: Int = 1200,
    val gamesPlayed: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val cleanBurracos: Int = 0,
    val semiCleanBurracos: Int = 0,
    val dirtyBurracos: Int = 0,
    val totalPointsScored: Int = 0,
    val currentWinStreak: Int = 0,
    val bestWinStreak: Int = 0
)

@Serializable
data class MatchHistoryEntry(
    val matchId: String,
    val mode: GameMode,
    val won: Boolean,
    val score: Int,
    val eloDelta: Int,
    val eloAfter: Int,
    val opponentSummary: String,
    val timestampMs: Long
)

@Serializable
data class LeaderboardEntry(
    val rank: Int,
    val playerId: String,
    val nickname: String,
    val provider: AuthProvider,
    val avatarUrl: String? = null,
    val elo: Int,
    val gamesPlayed: Int,
    val wins: Int,
    val winRatePercent: Int,
    val totalBurracos: Int
)

@Serializable
data class AuthProvidersStatus(
    val google: Boolean,
    val facebook: Boolean
)

@Serializable
data class ProfileResponse(
    val authenticated: Boolean,
    val profile: PlayerProfile? = null,
    val recentMatches: List<MatchHistoryEntry> = emptyList(),
    val providers: AuthProvidersStatus
)

@Serializable
enum class CapacityLevel {
    OPTIMAL,
    HIGH,
    FULL
}

@Serializable
data class ServerResourcesStatus(
    val activeTables: Int,
    val maxTables: Int,
    val availableTables: Int,
    val activePlayers: Int,
    val usedMemoryMb: Long,
    val maxMemoryMb: Long,
    val memoryUsagePercent: Int,
    val availableProcessors: Int,
    val level: CapacityLevel,
    val warningMessage: String? = null
)
