package com.example.burracoonline.server

import com.example.burracoonline.shared.engine.EloCalculator
import com.example.burracoonline.shared.model.GameMode
import com.example.burracoonline.shared.protocol.AuthProvider
import com.example.burracoonline.shared.protocol.BurracoJson
import com.example.burracoonline.shared.protocol.LeaderboardEntry
import com.example.burracoonline.shared.protocol.MatchHistoryEntry
import com.example.burracoonline.shared.protocol.PlayerProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.net.URI
import java.sql.Connection
import java.sql.DriverManager
import java.util.UUID

interface PlayerRepository {
    suspend fun getProfile(playerId: String): PlayerProfile?
    suspend fun ensureGuestProfile(playerId: String, nickname: String): PlayerProfile
    suspend fun upsertOAuthProfile(
        provider: AuthProvider,
        providerUserId: String,
        nickname: String,
        email: String?,
        avatarUrl: String?,
        linkGuestPlayerId: String? = null
    ): PlayerProfile
    suspend fun registerEmailAccount(
        email: String,
        nickname: String,
        passwordHash: String,
        linkGuestPlayerId: String? = null
    ): Result<PlayerProfile>
    suspend fun findEmailCredentials(email: String): Pair<PlayerProfile, String>?
    suspend fun updateNickname(playerId: String, nickname: String): PlayerProfile?
    suspend fun recordRoundBurracos(playerId: String, clean: Int, semiClean: Int, dirty: Int)
    suspend fun recordMatchResult(playerId: String, entry: MatchHistoryEntry, pointsScored: Int): PlayerProfile?
    suspend fun getRecentMatches(playerId: String, limit: Int = 20): List<MatchHistoryEntry>
    suspend fun getLeaderboard(limit: Int = 50): List<LeaderboardEntry>
}

@Serializable
private data class FileStorageSnapshot(
    val profiles: Map<String, PlayerProfile> = emptyMap(),
    val matches: Map<String, List<MatchHistoryEntry>> = emptyMap(),
    val passwordHashes: Map<String, String> = emptyMap()
)

class FilePlayerRepository(private val storageFile: File? = null) : PlayerRepository {
    private val mutex = Mutex()
    private val profiles = mutableMapOf<String, PlayerProfile>()
    private val matches = mutableMapOf<String, MutableList<MatchHistoryEntry>>()
    private val passwordHashes = mutableMapOf<String, String>()

    init {
        val file = storageFile
        if (file != null && file.exists()) {
            runCatching {
                val snapshot = BurracoJson.decodeFromString<FileStorageSnapshot>(file.readText())
                profiles.putAll(snapshot.profiles)
                snapshot.matches.forEach { (id, list) ->
                    matches[id] = list.toMutableList()
                }
                passwordHashes.putAll(snapshot.passwordHashes)
            }
        }
    }

    private fun persistLocked() {
        val file = storageFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            val snapshot = FileStorageSnapshot(
                profiles = profiles.toMap(),
                matches = matches.mapValues { it.value.toList() },
                passwordHashes = passwordHashes.toMap()
            )
            tmp.writeText(BurracoJson.encodeToString(snapshot))
            tmp.renameTo(file)
        }
    }

    override suspend fun getProfile(playerId: String): PlayerProfile? = mutex.withLock {
        profiles[playerId]
    }

    override suspend fun ensureGuestProfile(playerId: String, nickname: String): PlayerProfile = mutex.withLock {
        val existing = profiles[playerId]
        if (existing != null) {
            if (existing.nickname != nickname && nickname.isNotBlank()) {
                val updated = existing.copy(nickname = nickname)
                profiles[playerId] = updated
                persistLocked()
                return@withLock updated
            }
            return@withLock existing
        }
        val created = PlayerProfile(
            playerId = playerId,
            nickname = nickname.ifBlank { "Giocatore" },
            provider = AuthProvider.GUEST
        )
        profiles[playerId] = created
        persistLocked()
        created
    }

    override suspend fun upsertOAuthProfile(
        provider: AuthProvider,
        providerUserId: String,
        nickname: String,
        email: String?,
        avatarUrl: String?,
        linkGuestPlayerId: String?
    ): PlayerProfile = mutex.withLock {
        val existingOAuth = profiles.values.firstOrNull {
            it.provider == provider && it.providerUserId == providerUserId
        }
        if (existingOAuth != null) {
            val updated = existingOAuth.copy(
                nickname = nickname.ifBlank { existingOAuth.nickname },
                email = email ?: existingOAuth.email,
                avatarUrl = avatarUrl ?: existingOAuth.avatarUrl
            )
            profiles[updated.playerId] = updated
            persistLocked()
            return@withLock updated
        }

        val guestToUpgrade = linkGuestPlayerId?.let { id ->
            profiles[id]?.takeIf { it.provider == AuthProvider.GUEST }
        }
        if (guestToUpgrade != null) {
            val upgraded = guestToUpgrade.copy(
                nickname = nickname.ifBlank { guestToUpgrade.nickname },
                provider = provider,
                providerUserId = providerUserId,
                email = email,
                avatarUrl = avatarUrl
            )
            profiles[upgraded.playerId] = upgraded
            persistLocked()
            return@withLock upgraded
        }

        val newId = "${provider.name.lowercase()}_${UUID.randomUUID()}"
        val created = PlayerProfile(
            playerId = newId,
            nickname = nickname.ifBlank { "Giocatore" },
            provider = provider,
            providerUserId = providerUserId,
            email = email,
            avatarUrl = avatarUrl
        )
        profiles[newId] = created
        persistLocked()
        created
    }

    override suspend fun registerEmailAccount(
        email: String,
        nickname: String,
        passwordHash: String,
        linkGuestPlayerId: String?
    ): Result<PlayerProfile> = mutex.withLock {
        val normalized = email.trim().lowercase()
        if (profiles.values.any { it.provider == AuthProvider.EMAIL && it.email?.equals(normalized, ignoreCase = true) == true }) {
            return@withLock Result.failure(IllegalStateException("Esiste già un account registrato con questa email"))
        }

        val cleanNick = nickname.trim().take(18).ifEmpty { normalized.substringBefore('@').take(18) }
        val guestToUpgrade = linkGuestPlayerId?.let { id ->
            profiles[id]?.takeIf { it.provider == AuthProvider.GUEST }
        }
        val profile = if (guestToUpgrade != null) {
            guestToUpgrade.copy(
                nickname = cleanNick,
                provider = AuthProvider.EMAIL,
                providerUserId = normalized,
                email = normalized
            )
        } else {
            PlayerProfile(
                playerId = "email_${UUID.randomUUID()}",
                nickname = cleanNick,
                provider = AuthProvider.EMAIL,
                providerUserId = normalized,
                email = normalized
            )
        }
        profiles[profile.playerId] = profile
        passwordHashes[profile.playerId] = passwordHash
        persistLocked()
        Result.success(profile)
    }

    override suspend fun findEmailCredentials(email: String): Pair<PlayerProfile, String>? = mutex.withLock {
        val normalized = email.trim().lowercase()
        val profile = profiles.values.firstOrNull {
            it.provider == AuthProvider.EMAIL && it.email?.equals(normalized, ignoreCase = true) == true
        } ?: return@withLock null
        val hash = passwordHashes[profile.playerId] ?: return@withLock null
        profile to hash
    }

    override suspend fun updateNickname(playerId: String, nickname: String): PlayerProfile? = mutex.withLock {
        val existing = profiles[playerId] ?: return@withLock null
        val clean = nickname.trim().take(18).ifEmpty { return@withLock existing }
        val updated = existing.copy(nickname = clean)
        profiles[playerId] = updated
        persistLocked()
        updated
    }

    override suspend fun recordRoundBurracos(playerId: String, clean: Int, semiClean: Int, dirty: Int) {
        if (clean == 0 && semiClean == 0 && dirty == 0) return
        mutex.withLock {
            val existing = profiles[playerId] ?: return@withLock
            profiles[playerId] = existing.copy(
                cleanBurracos = existing.cleanBurracos + clean,
                semiCleanBurracos = existing.semiCleanBurracos + semiClean,
                dirtyBurracos = existing.dirtyBurracos + dirty
            )
            persistLocked()
        }
    }

    override suspend fun recordMatchResult(
        playerId: String,
        entry: MatchHistoryEntry,
        pointsScored: Int
    ): PlayerProfile? = mutex.withLock {
        val existing = profiles[playerId] ?: return@withLock null
        val nextStreak = if (entry.won) existing.currentWinStreak + 1 else 0
        val updated = existing.copy(
            elo = entry.eloAfter.coerceAtLeast(EloCalculator.MIN_ELO),
            peakElo = maxOf(existing.peakElo, entry.eloAfter),
            gamesPlayed = existing.gamesPlayed + 1,
            wins = existing.wins + if (entry.won) 1 else 0,
            losses = existing.losses + if (entry.won) 0 else 1,
            totalPointsScored = existing.totalPointsScored + pointsScored,
            currentWinStreak = nextStreak,
            bestWinStreak = maxOf(existing.bestWinStreak, nextStreak)
        )
        profiles[playerId] = updated
        val history = matches.getOrPut(playerId) { mutableListOf() }
        history.add(0, entry)
        if (history.size > 50) {
            history.subList(50, history.size).clear()
        }
        persistLocked()
        updated
    }

    override suspend fun getRecentMatches(playerId: String, limit: Int): List<MatchHistoryEntry> = mutex.withLock {
        matches[playerId].orEmpty().take(limit.coerceIn(1, 50))
    }

    override suspend fun getLeaderboard(limit: Int): List<LeaderboardEntry> = mutex.withLock {
        profiles.values
            .filter { it.gamesPlayed > 0 || it.provider != AuthProvider.GUEST }
            .sortedWith(compareByDescending<PlayerProfile> { it.elo }.thenByDescending { it.wins }.thenBy { it.nickname })
            .take(limit.coerceIn(1, 100))
            .mapIndexed { idx, p ->
                val winRate = if (p.gamesPlayed > 0) (p.wins * 100) / p.gamesPlayed else 0
                LeaderboardEntry(
                    rank = idx + 1,
                    playerId = p.playerId,
                    nickname = p.nickname,
                    provider = p.provider,
                    avatarUrl = p.avatarUrl,
                    elo = p.elo,
                    gamesPlayed = p.gamesPlayed,
                    wins = p.wins,
                    winRatePercent = winRate,
                    totalBurracos = p.cleanBurracos + p.semiCleanBurracos + p.dirtyBurracos
                )
            }
    }
}

class PostgresPlayerRepository(databaseUrl: String) : PlayerRepository {
    private val jdbcUrl: String
    private val dbUser: String?
    private val dbPassword: String?

    init {
        if (databaseUrl.startsWith("jdbc:")) {
            jdbcUrl = databaseUrl
            dbUser = null
            dbPassword = null
        } else {
            val uri = URI(databaseUrl)
            val userInfo = uri.userInfo?.split(":", limit = 2)
            dbUser = userInfo?.getOrNull(0)
            dbPassword = userInfo?.getOrNull(1)
            val portPart = if (uri.port > 0) ":${uri.port}" else ""
            val queryPart = if (!uri.query.isNullOrBlank()) "?${uri.query}" else ""
            jdbcUrl = "jdbc:postgresql://${uri.host}$portPart${uri.path}$queryPart"
        }

        withConnection { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute(
                    """
                    CREATE TABLE IF NOT EXISTS players (
                        player_id TEXT PRIMARY KEY,
                        nickname TEXT NOT NULL,
                        provider TEXT NOT NULL DEFAULT 'GUEST',
                        provider_user_id TEXT,
                        email TEXT,
                        avatar_url TEXT,
                        password_hash TEXT,
                        elo INT NOT NULL DEFAULT 1200,
                        peak_elo INT NOT NULL DEFAULT 1200,
                        games_played INT NOT NULL DEFAULT 0,
                        wins INT NOT NULL DEFAULT 0,
                        losses INT NOT NULL DEFAULT 0,
                        clean_burracos INT NOT NULL DEFAULT 0,
                        semi_clean_burracos INT NOT NULL DEFAULT 0,
                        dirty_burracos INT NOT NULL DEFAULT 0,
                        total_points_scored INT NOT NULL DEFAULT 0,
                        current_win_streak INT NOT NULL DEFAULT 0,
                        best_win_streak INT NOT NULL DEFAULT 0,
                        UNIQUE (provider, provider_user_id)
                    )
                    """.trimIndent()
                )
                stmt.execute(
                    """
                    CREATE TABLE IF NOT EXISTS match_history (
                        id BIGSERIAL PRIMARY KEY,
                        player_id TEXT NOT NULL REFERENCES players(player_id) ON DELETE CASCADE,
                        match_id TEXT NOT NULL,
                        mode TEXT NOT NULL,
                        won BOOLEAN NOT NULL,
                        score INT NOT NULL,
                        elo_delta INT NOT NULL,
                        elo_after INT NOT NULL,
                        opponent_summary TEXT NOT NULL,
                        timestamp_ms BIGINT NOT NULL
                    )
                    """.trimIndent()
                )
                stmt.execute("ALTER TABLE players ADD COLUMN IF NOT EXISTS password_hash TEXT")
                stmt.execute("CREATE INDEX IF NOT EXISTS idx_match_history_player ON match_history(player_id, timestamp_ms DESC)")
            }
        }
    }

    private fun <T> withConnection(block: (Connection) -> T): T {
        val conn = if (dbUser != null) {
            DriverManager.getConnection(jdbcUrl, dbUser, dbPassword)
        } else {
            DriverManager.getConnection(jdbcUrl)
        }
        return conn.use(block)
    }

    private fun java.sql.ResultSet.toProfile(): PlayerProfile = PlayerProfile(
        playerId = getString("player_id"),
        nickname = getString("nickname"),
        provider = runCatching { AuthProvider.valueOf(getString("provider")) }.getOrDefault(AuthProvider.GUEST),
        providerUserId = getString("provider_user_id"),
        email = getString("email"),
        avatarUrl = getString("avatar_url"),
        elo = getInt("elo"),
        peakElo = getInt("peak_elo"),
        gamesPlayed = getInt("games_played"),
        wins = getInt("wins"),
        losses = getInt("losses"),
        cleanBurracos = getInt("clean_burracos"),
        semiCleanBurracos = getInt("semi_clean_burracos"),
        dirtyBurracos = getInt("dirty_burracos"),
        totalPointsScored = getInt("total_points_scored"),
        currentWinStreak = getInt("current_win_streak"),
        bestWinStreak = getInt("best_win_streak")
    )

    override suspend fun getProfile(playerId: String): PlayerProfile? = withContext(Dispatchers.IO) {
        withConnection { conn ->
            conn.prepareStatement("SELECT * FROM players WHERE player_id = ?").use { ps ->
                ps.setString(1, playerId)
                ps.executeQuery().use { rs -> if (rs.next()) rs.toProfile() else null }
            }
        }
    }

    override suspend fun ensureGuestProfile(playerId: String, nickname: String): PlayerProfile = withContext(Dispatchers.IO) {
        val cleanNick = nickname.ifBlank { "Giocatore" }
        withConnection { conn ->
            conn.prepareStatement(
                "INSERT INTO players (player_id, nickname, provider) VALUES (?, ?, 'GUEST') ON CONFLICT (player_id) DO NOTHING"
            ).use { ps ->
                ps.setString(1, playerId)
                ps.setString(2, cleanNick)
                ps.executeUpdate()
            }
            conn.prepareStatement("UPDATE players SET nickname = ? WHERE player_id = ? AND provider = 'GUEST'").use { ps ->
                ps.setString(1, cleanNick)
                ps.setString(2, playerId)
                ps.executeUpdate()
            }
            conn.prepareStatement("SELECT * FROM players WHERE player_id = ?").use { ps ->
                ps.setString(1, playerId)
                ps.executeQuery().use { rs -> rs.next(); rs.toProfile() }
            }
        }
    }

    override suspend fun upsertOAuthProfile(
        provider: AuthProvider,
        providerUserId: String,
        nickname: String,
        email: String?,
        avatarUrl: String?,
        linkGuestPlayerId: String?
    ): PlayerProfile = withContext(Dispatchers.IO) {
        withConnection { conn ->
            val existing = conn.prepareStatement(
                "SELECT * FROM players WHERE provider = ? AND provider_user_id = ?"
            ).use { ps ->
                ps.setString(1, provider.name)
                ps.setString(2, providerUserId)
                ps.executeQuery().use { rs -> if (rs.next()) rs.toProfile() else null }
            }
            if (existing != null) {
                conn.prepareStatement(
                    "UPDATE players SET nickname = ?, email = COALESCE(?, email), avatar_url = COALESCE(?, avatar_url) WHERE player_id = ?"
                ).use { ps ->
                    ps.setString(1, nickname.ifBlank { existing.nickname })
                    ps.setString(2, email)
                    ps.setString(3, avatarUrl)
                    ps.setString(4, existing.playerId)
                    ps.executeUpdate()
                }
                return@withConnection conn.prepareStatement("SELECT * FROM players WHERE player_id = ?").use { ps ->
                    ps.setString(1, existing.playerId)
                    ps.executeQuery().use { rs -> rs.next(); rs.toProfile() }
                }
            }

            if (linkGuestPlayerId != null) {
                val upgradedRows = conn.prepareStatement(
                    """
                    UPDATE players
                    SET nickname = ?, provider = ?, provider_user_id = ?, email = ?, avatar_url = ?
                    WHERE player_id = ? AND provider = 'GUEST'
                    """.trimIndent()
                ).use { ps ->
                    ps.setString(1, nickname.ifBlank { "Giocatore" })
                    ps.setString(2, provider.name)
                    ps.setString(3, providerUserId)
                    ps.setString(4, email)
                    ps.setString(5, avatarUrl)
                    ps.setString(6, linkGuestPlayerId)
                    ps.executeUpdate()
                }
                if (upgradedRows > 0) {
                    return@withConnection conn.prepareStatement("SELECT * FROM players WHERE player_id = ?").use { ps ->
                        ps.setString(1, linkGuestPlayerId)
                        ps.executeQuery().use { rs -> rs.next(); rs.toProfile() }
                    }
                }
            }

            val newId = "${provider.name.lowercase()}_${UUID.randomUUID()}"
            conn.prepareStatement(
                """
                INSERT INTO players (player_id, nickname, provider, provider_user_id, email, avatar_url)
                VALUES (?, ?, ?, ?, ?, ?)
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, newId)
                ps.setString(2, nickname.ifBlank { "Giocatore" })
                ps.setString(3, provider.name)
                ps.setString(4, providerUserId)
                ps.setString(5, email)
                ps.setString(6, avatarUrl)
                ps.executeUpdate()
            }
            conn.prepareStatement("SELECT * FROM players WHERE player_id = ?").use { ps ->
                ps.setString(1, newId)
                ps.executeQuery().use { rs -> rs.next(); rs.toProfile() }
            }
        }
    }

    override suspend fun registerEmailAccount(
        email: String,
        nickname: String,
        passwordHash: String,
        linkGuestPlayerId: String?
    ): Result<PlayerProfile> = withContext(Dispatchers.IO) {
        val normalized = email.trim().lowercase()
        val cleanNick = nickname.trim().take(18).ifEmpty { normalized.substringBefore('@').take(18) }
        withConnection { conn ->
            val exists = conn.prepareStatement(
                "SELECT 1 FROM players WHERE provider = 'EMAIL' AND LOWER(email) = LOWER(?)"
            ).use { ps ->
                ps.setString(1, normalized)
                ps.executeQuery().use { rs -> rs.next() }
            }
            if (exists) {
                return@withConnection Result.failure(IllegalStateException("Esiste già un account registrato con questa email"))
            }

            if (linkGuestPlayerId != null) {
                val upgradedRows = conn.prepareStatement(
                    """
                    UPDATE players
                    SET nickname = ?, provider = 'EMAIL', provider_user_id = ?, email = ?, password_hash = ?
                    WHERE player_id = ? AND provider = 'GUEST'
                    """.trimIndent()
                ).use { ps ->
                    ps.setString(1, cleanNick)
                    ps.setString(2, normalized)
                    ps.setString(3, normalized)
                    ps.setString(4, passwordHash)
                    ps.setString(5, linkGuestPlayerId)
                    ps.executeUpdate()
                }
                if (upgradedRows > 0) {
                    val upgraded = conn.prepareStatement("SELECT * FROM players WHERE player_id = ?").use { ps ->
                        ps.setString(1, linkGuestPlayerId)
                        ps.executeQuery().use { rs -> rs.next(); rs.toProfile() }
                    }
                    return@withConnection Result.success(upgraded)
                }
            }

            val newId = "email_${UUID.randomUUID()}"
            conn.prepareStatement(
                """
                INSERT INTO players (player_id, nickname, provider, provider_user_id, email, password_hash)
                VALUES (?, ?, 'EMAIL', ?, ?, ?)
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, newId)
                ps.setString(2, cleanNick)
                ps.setString(3, normalized)
                ps.setString(4, normalized)
                ps.setString(5, passwordHash)
                ps.executeUpdate()
            }
            val created = conn.prepareStatement("SELECT * FROM players WHERE player_id = ?").use { ps ->
                ps.setString(1, newId)
                ps.executeQuery().use { rs -> rs.next(); rs.toProfile() }
            }
            Result.success(created)
        }
    }

    override suspend fun findEmailCredentials(email: String): Pair<PlayerProfile, String>? = withContext(Dispatchers.IO) {
        val normalized = email.trim().lowercase()
        withConnection { conn ->
            conn.prepareStatement(
                "SELECT * FROM players WHERE provider = 'EMAIL' AND LOWER(email) = LOWER(?)"
            ).use { ps ->
                ps.setString(1, normalized)
                ps.executeQuery().use { rs ->
                    if (!rs.next()) return@withConnection null
                    val hash = rs.getString("password_hash") ?: return@withConnection null
                    rs.toProfile() to hash
                }
            }
        }
    }

    override suspend fun updateNickname(playerId: String, nickname: String): PlayerProfile? = withContext(Dispatchers.IO) {
        val clean = nickname.trim().take(18).ifEmpty { return@withContext getProfile(playerId) }
        withConnection { conn ->
            conn.prepareStatement("UPDATE players SET nickname = ? WHERE player_id = ?").use { ps ->
                ps.setString(1, clean)
                ps.setString(2, playerId)
                ps.executeUpdate()
            }
            conn.prepareStatement("SELECT * FROM players WHERE player_id = ?").use { ps ->
                ps.setString(1, playerId)
                ps.executeQuery().use { rs -> if (rs.next()) rs.toProfile() else null }
            }
        }
    }

    override suspend fun recordRoundBurracos(playerId: String, clean: Int, semiClean: Int, dirty: Int) {
        if (clean == 0 && semiClean == 0 && dirty == 0) return
        withContext(Dispatchers.IO) {
            withConnection { conn ->
                conn.prepareStatement(
                    """
                    UPDATE players
                    SET clean_burracos = clean_burracos + ?,
                        semi_clean_burracos = semi_clean_burracos + ?,
                        dirty_burracos = dirty_burracos + ?
                    WHERE player_id = ?
                    """.trimIndent()
                ).use { ps ->
                    ps.setInt(1, clean)
                    ps.setInt(2, semiClean)
                    ps.setInt(3, dirty)
                    ps.setString(4, playerId)
                    ps.executeUpdate()
                }
            }
        }
    }

    override suspend fun recordMatchResult(
        playerId: String,
        entry: MatchHistoryEntry,
        pointsScored: Int
    ): PlayerProfile? = withContext(Dispatchers.IO) {
        withConnection { conn ->
            val current = conn.prepareStatement("SELECT * FROM players WHERE player_id = ?").use { ps ->
                ps.setString(1, playerId)
                ps.executeQuery().use { rs -> if (rs.next()) rs.toProfile() else null }
            } ?: return@withConnection null

            val nextElo = entry.eloAfter.coerceAtLeast(EloCalculator.MIN_ELO)
            val nextPeak = maxOf(current.peakElo, nextElo)
            val nextStreak = if (entry.won) current.currentWinStreak + 1 else 0
            val nextBestStreak = maxOf(current.bestWinStreak, nextStreak)

            conn.prepareStatement(
                """
                UPDATE players
                SET elo = ?, peak_elo = ?, games_played = games_played + 1,
                    wins = wins + ?, losses = losses + ?,
                    total_points_scored = total_points_scored + ?,
                    current_win_streak = ?, best_win_streak = ?
                WHERE player_id = ?
                """.trimIndent()
            ).use { ps ->
                ps.setInt(1, nextElo)
                ps.setInt(2, nextPeak)
                ps.setInt(3, if (entry.won) 1 else 0)
                ps.setInt(4, if (entry.won) 0 else 1)
                ps.setInt(5, pointsScored)
                ps.setInt(6, nextStreak)
                ps.setInt(7, nextBestStreak)
                ps.setString(8, playerId)
                ps.executeUpdate()
            }
            conn.prepareStatement(
                """
                INSERT INTO match_history (player_id, match_id, mode, won, score, elo_delta, elo_after, opponent_summary, timestamp_ms)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, playerId)
                ps.setString(2, entry.matchId)
                ps.setString(3, entry.mode.name)
                ps.setBoolean(4, entry.won)
                ps.setInt(5, entry.score)
                ps.setInt(6, entry.eloDelta)
                ps.setInt(7, nextElo)
                ps.setString(8, entry.opponentSummary)
                ps.setLong(9, entry.timestampMs)
                ps.executeUpdate()
            }
            conn.prepareStatement("SELECT * FROM players WHERE player_id = ?").use { ps ->
                ps.setString(1, playerId)
                ps.executeQuery().use { rs -> rs.next(); rs.toProfile() }
            }
        }
    }

    override suspend fun getRecentMatches(playerId: String, limit: Int): List<MatchHistoryEntry> = withContext(Dispatchers.IO) {
        withConnection { conn ->
            conn.prepareStatement(
                "SELECT * FROM match_history WHERE player_id = ? ORDER BY timestamp_ms DESC LIMIT ?"
            ).use { ps ->
                ps.setString(1, playerId)
                ps.setInt(2, limit.coerceIn(1, 50))
                ps.executeQuery().use { rs ->
                    val list = mutableListOf<MatchHistoryEntry>()
                    while (rs.next()) {
                        list.add(
                            MatchHistoryEntry(
                                matchId = rs.getString("match_id"),
                                mode = runCatching { GameMode.valueOf(rs.getString("mode")) }.getOrDefault(GameMode.ONE_VS_ONE),
                                won = rs.getBoolean("won"),
                                score = rs.getInt("score"),
                                eloDelta = rs.getInt("elo_delta"),
                                eloAfter = rs.getInt("elo_after"),
                                opponentSummary = rs.getString("opponent_summary"),
                                timestampMs = rs.getLong("timestamp_ms")
                            )
                        )
                    }
                    list
                }
            }
        }
    }

    override suspend fun getLeaderboard(limit: Int): List<LeaderboardEntry> = withContext(Dispatchers.IO) {
        withConnection { conn ->
            conn.prepareStatement(
                """
                SELECT * FROM players
                WHERE games_played > 0 OR provider <> 'GUEST'
                ORDER BY elo DESC, wins DESC, nickname ASC
                LIMIT ?
                """.trimIndent()
            ).use { ps ->
                ps.setInt(1, limit.coerceIn(1, 100))
                ps.executeQuery().use { rs ->
                    val list = mutableListOf<LeaderboardEntry>()
                    var rank = 1
                    while (rs.next()) {
                        val p = rs.toProfile()
                        val winRate = if (p.gamesPlayed > 0) (p.wins * 100) / p.gamesPlayed else 0
                        list.add(
                            LeaderboardEntry(
                                rank = rank++,
                                playerId = p.playerId,
                                nickname = p.nickname,
                                provider = p.provider,
                                avatarUrl = p.avatarUrl,
                                elo = p.elo,
                                gamesPlayed = p.gamesPlayed,
                                wins = p.wins,
                                winRatePercent = winRate,
                                totalBurracos = p.cleanBurracos + p.semiCleanBurracos + p.dirtyBurracos
                            )
                        )
                    }
                    list
                }
            }
        }
    }
}

fun createPlayerRepositoryFromEnv(): PlayerRepository {
    val dbUrl = System.getenv("DATABASE_URL")?.trim()
    if (!dbUrl.isNullOrEmpty()) {
        return PostgresPlayerRepository(dbUrl)
    }
    val dataDir = System.getenv("DATA_DIR")?.takeIf { it.isNotBlank() } ?: "data"
    return FilePlayerRepository(File(dataDir, "players.json"))
}
