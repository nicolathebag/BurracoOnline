const SUIT_SYMBOL = {
  HEARTS: '♥',
  DIAMONDS: '♦',
  CLUBS: '♣',
  SPADES: '♠'
};

const SUIT_ORDINAL = {
  HEARTS: 0,
  DIAMONDS: 1,
  CLUBS: 2,
  SPADES: 3
};

const RANK_SYMBOL = {
  JOKER: '★',
  ACE: 'A',
  TWO: '2',
  THREE: '3',
  FOUR: '4',
  FIVE: '5',
  SIX: '6',
  SEVEN: '7',
  EIGHT: '8',
  NINE: '9',
  TEN: '10',
  JACK: 'J',
  QUEEN: 'Q',
  KING: 'K'
};

const RANK_ORDER = {
  JOKER: 0,
  ACE: 1,
  TWO: 2,
  THREE: 3,
  FOUR: 4,
  FIVE: 5,
  SIX: 6,
  SEVEN: 7,
  EIGHT: 8,
  NINE: 9,
  TEN: 10,
  JACK: 11,
  QUEEN: 12,
  KING: 13
};

const BURRACO_META = {
  CLEAN: { label: 'Pulito', bonus: 200 },
  SEMI_CLEAN: { label: 'Semipulito', bonus: 150 },
  DIRTY: { label: 'Sporco', bonus: 100 }
};

const MODES = [
  { id: 'ONE_VS_ONE', title: '1 vs 1', short: '1v1', count: 2, sub: 'Duello classico • 2 pozzetti da 11 carte' },
  { id: 'TWO_VS_TWO', title: '2 vs 2', short: '2v2', count: 4, sub: 'Partita a coppie • Giochi e pozzetto condivisi' },
  { id: 'THREE_PLAYERS', title: '3 Giocatori (FIBUR 18+11)', short: '3P', count: 3, sub: 'Il primo prende 18 carte e gioca da solo contro gli altri due alleati' }
];

const QUICK_PHRASES = [
  'Buona partita!',
  'Bel Burraco!',
  'Ottima mossa!',
  'Tocca a te!',
  'Grazie compagno!',
  'Che fortuna!'
];

const urlParams = new URLSearchParams(window.location.search);
const initialJoin = (urlParams.get('join') || '').toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 6);

const state = {
  screen: 'HOME', // HOME | MATCHMAKING | ROOM_LOBBY | GAME_TABLE
  nickname: localStorage.getItem('burraco_nickname') || 'Giocatore',
  playerId: localStorage.getItem('burraco_player_id') || null,
  selectedMode: 'ONE_VS_ONE',
  selectedTargetScore: 1005,
  joinCode: initialJoin,
  inviteCodeFromUrl: initialJoin,
  connectionStatus: 'disconnected', // disconnected | connecting | connected | error
  matchmaking: null,
  room: null,
  game: null,
  selectedCardIds: new Set(),
  sortMode: 'SUIT', // SUIT | RANK
  chatOpen: false,
  toast: null,
  installPrompt: null,
  pendingAutoFillBots: false
};

let ws = null;
let toastTimer = null;
let slowConnectTimer = null;
let pendingActionAfterOpen = null;

function esc(value) {
  return String(value ?? '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;');
}

function modeInfo(modeId) {
  return MODES.find((m) => m.id === modeId) || MODES[0];
}

function wsUrl() {
  const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  return `${proto}//${window.location.host}/ws`;
}

function showToast(message) {
  state.toast = message;
  clearTimeout(toastTimer);
  renderToast();
  toastTimer = setTimeout(() => {
    if (state.toast === message) {
      state.toast = null;
      renderToast();
    }
  }, 3200);
}

function renderToast() {
  const host = document.getElementById('toast-host');
  if (!host) return;
  host.innerHTML = state.toast ? `<div class="toast">${esc(state.toast)}</div>` : '';
}

function sendRaw(obj) {
  if (ws && ws.readyState === WebSocket.OPEN) {
    ws.send(JSON.stringify(obj));
    return true;
  }
  return false;
}

function connectAndRun(action) {
  const nick = state.nickname.trim() || 'Giocatore';
  state.nickname = nick;
  localStorage.setItem('burraco_nickname', nick);

  if (ws && ws.readyState === WebSocket.OPEN) {
    sendRaw({ type: 'auth', nickname: nick, existingPlayerId: state.playerId });
    action();
    return;
  }

  pendingActionAfterOpen = action;
  if (ws && ws.readyState === WebSocket.CONNECTING) {
    return;
  }

  state.connectionStatus = 'connecting';
  render();

  clearTimeout(slowConnectTimer);
  slowConnectTimer = setTimeout(() => {
    if (state.connectionStatus === 'connecting') {
      showToast('Connessione al server... (su Render Free il primo avvio richiede ~50s)');
    }
  }, 3000);

  const socket = new WebSocket(wsUrl());
  ws = socket;

  socket.onopen = () => {
    clearTimeout(slowConnectTimer);
    state.connectionStatus = 'connected';
    sendRaw({ type: 'auth', nickname: state.nickname, existingPlayerId: state.playerId });
    if (pendingActionAfterOpen) {
      const fn = pendingActionAfterOpen;
      pendingActionAfterOpen = null;
      fn();
    }
    render();
  };

  socket.onmessage = (event) => {
    let msg;
    try {
      msg = JSON.parse(event.data);
    } catch {
      return;
    }
    handleServerMessage(msg);
  };

  socket.onerror = () => {
    clearTimeout(slowConnectTimer);
    state.connectionStatus = 'error';
    showToast('Errore di connessione al server');
    render();
  };

  socket.onclose = () => {
    clearTimeout(slowConnectTimer);
    if (ws === socket) {
      ws = null;
      if (state.connectionStatus !== 'error') {
        state.connectionStatus = 'disconnected';
      }
      render();
    }
  };
}

function handleServerMessage(msg) {
  switch (msg.type) {
    case 'auth_ok':
      state.playerId = msg.playerId;
      state.nickname = msg.nickname;
      localStorage.setItem('burraco_player_id', msg.playerId);
      localStorage.setItem('burraco_nickname', msg.nickname);
      render();
      break;

    case 'matchmaking_status':
      state.screen = 'MATCHMAKING';
      state.matchmaking = {
        mode: msg.mode,
        waitingCount: msg.waitingCount,
        neededCount: msg.neededCount
      };
      render();
      break;

    case 'room_updated':
      state.room = msg.room;
      state.matchmaking = null;
      if (state.pendingAutoFillBots && !msg.room.gameStarted && msg.room.hostPlayerId === state.playerId) {
        state.pendingAutoFillBots = false;
        sendRaw({ type: 'fill_bots_and_start' });
        return;
      }
      state.screen = (msg.room.gameStarted || state.screen === 'GAME_TABLE') ? 'GAME_TABLE' : 'ROOM_LOBBY';
      render();
      break;

    case 'room_left':
      state.screen = 'HOME';
      state.matchmaking = null;
      state.room = null;
      state.game = null;
      state.selectedCardIds.clear();
      state.chatOpen = false;
      render();
      break;

    case 'game_state': {
      state.game = msg.state;
      state.matchmaking = null;
      state.screen = 'GAME_TABLE';
      const validIds = new Set((msg.state.myHand || []).map((c) => c.id));
      for (const id of Array.from(state.selectedCardIds)) {
        if (!validIds.has(id)) state.selectedCardIds.delete(id);
      }
      render();
      break;
    }

    case 'quick_chat':
      showToast(`${msg.senderName}: ${msg.message}`);
      break;

    case 'error':
      showToast(msg.message || 'Errore');
      break;
  }
}

function getSortedHand() {
  const hand = [...(state.game?.myHand || [])];
  hand.sort((a, b) => {
    const aj = a.rank === 'JOKER' ? 1 : 0;
    const bj = b.rank === 'JOKER' ? 1 : 0;
    if (aj !== bj) return aj - bj;
    if (state.sortMode === 'SUIT') {
      const as = a.suit ? SUIT_ORDINAL[a.suit] : 99;
      const bs = b.suit ? SUIT_ORDINAL[b.suit] : 99;
      if (as !== bs) return as - bs;
      if (RANK_ORDER[a.rank] !== RANK_ORDER[b.rank]) return RANK_ORDER[a.rank] - RANK_ORDER[b.rank];
      return a.id - b.id;
    }
    if (RANK_ORDER[a.rank] !== RANK_ORDER[b.rank]) return RANK_ORDER[a.rank] - RANK_ORDER[b.rank];
    const as = a.suit ? SUIT_ORDINAL[a.suit] : 99;
    const bs = b.suit ? SUIT_ORDINAL[b.suit] : 99;
    if (as !== bs) return as - bs;
    return a.id - b.id;
  });
  return hand;
}

function renderCardHtml(card, opts = {}) {
  const { compact = false, pileTop = false, selected = false, selectable = false } = opts;
  const isJoker = card.rank === 'JOKER';
  const isPinella = card.rank === 'TWO';
  const isRed = card.suit === 'HEARTS' || card.suit === 'DIAMONDS';
  const cls = [
    'card',
    isJoker ? 'joker' : isRed ? 'red' : 'black',
    isPinella ? 'pinella' : '',
    compact ? 'compact' : '',
    pileTop ? 'pile-top' : '',
    selected ? 'selected' : ''
  ].filter(Boolean).join(' ');

  const attrs = selectable ? `data-action="toggle-card" data-card-id="${card.id}"` : '';

  if (isJoker) {
    return `
      <div class="${cls}" ${attrs}>
        <div class="card-center">
          <span>★</span>
          ${!compact ? '<span class="card-joker-label">JOLLY</span>' : ''}
        </div>
      </div>
    `;
  }

  const rSym = RANK_SYMBOL[card.rank] || card.rank;
  const sSym = card.suit ? (SUIT_SYMBOL[card.suit] || '') : '';
  const bottomHtml = isPinella
    ? `<span class="pin-badge">${compact ? 'P' : 'PIN'}</span>`
    : (!compact ? `<span class="card-bottom-rank">${esc(rSym)}</span>` : '');

  return `
    <div class="${cls}" ${attrs}>
      <div class="card-corner">
        <span class="card-rank">${esc(rSym)}</span>
        <span class="card-suit-sm">${esc(sSym)}</span>
      </div>
      ${!compact ? `<div class="card-center">${esc(sSym)}</div>` : ''}
      ${bottomHtml}
    </div>
  `;
}

function renderHome() {
  const statusMap = {
    connected: 'Connesso al server',
    connecting: 'Connessione in corso...',
    error: 'Errore di connessione',
    disconnected: 'Pronto (si connette all\'avvio partita)'
  };
  const mode = modeInfo(state.selectedMode);

  return `
    <div class="screen screen-scroll">
      <div class="brand-row">
        <div class="brand-left">
          <img class="brand-icon" src="/icons/icon-192.png" alt="Burraco Online" />
          <div>
            <h1 class="brand-title">Burraco Online</h1>
            <p class="brand-sub">1 vs 1 • 2 vs 2 • 3 Giocatori FIBUR</p>
          </div>
        </div>
        ${state.installPrompt ? '<button class="btn btn-outline-gold btn-sm" data-action="install-pwa">Installa</button>' : ''}
      </div>

      ${state.inviteCodeFromUrl ? `
        <div class="invite-banner">
          <span>Invito stanza: <strong>${esc(state.inviteCodeFromUrl)}</strong></span>
          <button class="btn btn-gold btn-sm" data-action="join-room">Entra ora</button>
        </div>
      ` : ''}

      <div class="panel">
        <label class="field-label" for="nickname-input">Il tuo Nickname</label>
        <input id="nickname-input" class="input" type="text" maxlength="18" value="${esc(state.nickname)}" placeholder="Il tuo nome" />
        <div class="conn-pill">
          <span class="conn-dot ${state.connectionStatus}"></span>
          <span>${esc(statusMap[state.connectionStatus] || '')}</span>
        </div>
      </div>

      <h2 class="section-label">Scegli Modalità</h2>
      <div class="mode-list">
        ${MODES.map((m) => `
          <button class="mode-card ${state.selectedMode === m.id ? 'selected' : ''}" data-action="select-mode" data-mode="${m.id}">
            <div>
              <div class="mode-card-title">${esc(m.title)}</div>
              <div class="mode-card-sub">${esc(m.sub)}</div>
            </div>
            <span class="mode-radio"></span>
          </button>
        `).join('')}
      </div>

      <div class="chips-row">
        <span class="muted">Traguardo punti:</span>
        ${[1005, 2005].map((pt) => `
          <button class="chip ${state.selectedTargetScore === pt ? 'selected' : ''}" data-action="select-score" data-score="${pt}">${pt} pt</button>
        `).join('')}
      </div>

      <button class="btn btn-gold btn-full" data-action="quick-match">
        ▶ Partita Veloce Online (${esc(mode.short)})
      </button>

      <button class="btn btn-outline-gold btn-full" data-action="create-room">
        Crea Stanza Privata
      </button>

      <div class="join-row">
        <input id="join-code-input" class="input" type="text" maxlength="6" value="${esc(state.joinCode)}" placeholder="CODICE STANZA" />
        <button class="btn btn-surface" data-action="join-room">Entra</button>
      </div>

      <hr class="divider" />

      <button class="btn btn-outline btn-full" data-action="play-bots">
        🤖 Gioca Subito vs Bot (${esc(mode.short)})
      </button>
    </div>
  `;
}

function renderMatchmaking() {
  const mm = state.matchmaking;
  const m = modeInfo(mm?.mode || state.selectedMode);
  return `
    <div class="screen screen-center">
      <div class="panel panel-gold mm-card">
        <div class="spinner"></div>
        <h2 class="mm-title">Ricerca giocatori...</h2>
        <p class="mm-sub">Modalità: ${esc(m.title)}</p>
        <p class="mm-count">${mm ? mm.waitingCount : 1} / ${mm ? mm.neededCount : m.count} pronti in coda</p>
        <button class="btn btn-outline btn-full" data-action="cancel-matchmaking">Annulla</button>
      </div>
    </div>
  `;
}

function renderLobby() {
  const room = state.room;
  if (!room) return renderHome();
  const isHost = room.hostPlayerId === state.playerId;
  const isFull = room.seats.every((s) => Boolean(s.playerId));
  const m = modeInfo(room.mode);

  return `
    <div class="screen screen-scroll">
      <div class="lobby-header">
        <button class="btn-icon" data-action="leave" aria-label="Esci">←</button>
        <div>
          <h2 class="lobby-title">Stanza Privata</h2>
          <p class="lobby-sub">${esc(m.title)} • Traguardo ${room.targetScore} pt</p>
        </div>
      </div>

      <div class="panel panel-gold room-code-card">
        <div>
          <div class="field-label" style="margin-bottom:2px">Codice Stanza</div>
          <div class="room-code-value">${esc(room.roomCode)}</div>
        </div>
        <div class="room-code-actions">
          <button class="btn btn-outline-gold btn-sm" data-action="copy-code">Copia</button>
          <button class="btn btn-gold btn-sm" data-action="copy-link">Invita</button>
        </div>
      </div>

      ${room.mode === 'TWO_VS_TWO'
        ? '<p class="info-text">Tocca un posto libero per scegliere la squadra (Squadra A o Squadra B).</p>'
        : room.mode === 'THREE_PLAYERS'
          ? '<p class="info-text">Regola ufficiale FIBUR: pozzetto da 18 carte per chi esaurisce per primo e alleanza tra gli altri due.</p>'
          : ''}

      <div class="seats-list">
        ${room.seats.map((seat) => {
          const isMe = seat.playerId === state.playerId;
          const occupied = Boolean(seat.playerId);
          const status = seat.isBot ? 'BOT' : (seat.connected ? 'ONLINE' : 'OFFLINE');
          return `
            <button class="seat-card ${isMe ? 'me' : ''}" data-action="swap-seat" data-seat="${seat.seatIndex}" ${isMe ? 'disabled' : ''}>
              <div>
                <div class="seat-team">${esc(seat.teamLabel)}</div>
                <div class="seat-name ${occupied ? '' : 'empty'}">
                  ${occupied ? `${esc(seat.name)}${isMe ? ' (Tu)' : ''}` : 'Posto libero — tocca per spostarti'}
                </div>
              </div>
              ${occupied ? `<span class="seat-status ${seat.connected ? '' : 'offline'}">${status}</span>` : ''}
            </button>
          `;
        }).join('')}
      </div>

      <div class="lobby-footer">
        ${isHost ? `
          <button class="btn btn-gold btn-full" data-action="start-room" ${isFull ? '' : 'disabled'}>
            ▶ Inizia Partita
          </button>
          ${!isFull ? `
            <button class="btn btn-outline-gold btn-full" data-action="fill-bots">
              🤖 Riempi con Bot e Inizia
            </button>
          ` : ''}
        ` : '<p class="info-text" style="text-align:center">In attesa che l\'host avvii la partita...</p>'}
      </div>
    </div>
  `;
}

function renderMeldSection(title, team, canAttach) {
  return `
    <div class="melds-section ${canAttach ? 'attachable' : ''}">
      <div class="melds-title">${esc(title)}</div>
      ${team.melds.length === 0 ? '<div class="melds-empty">Nessun gioco calato</div>' : `
        <div class="melds-strip">
          ${team.melds.map((meld) => {
            const b = BURRACO_META[meld.burracoType];
            const attrs = canAttach ? `data-action="attach-meld" data-meld-id="${esc(meld.id)}"` : '';
            return `
              <div class="meld-box ${canAttach ? 'attachable' : ''}" ${attrs}>
                <div class="meld-meta">
                  ${b ? `<span class="burraco-badge ${meld.burracoType}">${b.label} +${b.bonus}</span>` : ''}
                  ${canAttach ? '<span class="attach-hint">+ Attacca</span>' : ''}
                </div>
                <div class="meld-cards">
                  ${meld.cards.map((c) => renderCardHtml(c, { compact: true })).join('')}
                </div>
              </div>
            `;
          }).join('')}
        </div>
      `}
    </div>
  `;
}

function renderSummaryModal(summary) {
  const subtitle = summary.matchFinished && summary.winnerName
    ? `Vince ${summary.winnerName}!`
    : summary.endedByEmptyDeck
      ? 'Tallone esaurito (nessuna chiusura)'
      : summary.closedByPlayerName
        ? `Chiusura di ${summary.closedByPlayerName}`
        : '';

  return `
    <div class="modal-backdrop">
      <div class="modal-card">
        <div>
          <h2 class="modal-title">${summary.matchFinished ? 'Partita Conclusa!' : `Fine Smazzata ${summary.roundNumber}`}</h2>
          ${subtitle ? `<p class="modal-sub">${esc(subtitle)}</p>` : ''}
        </div>
        <div class="modal-body">
          ${summary.entries.map((e) => `
            <div class="score-box">
              <div class="score-head">
                <span>${esc(e.label)}</span>
                <span class="pts">${e.awardedPoints >= 0 ? '+' : ''}${e.awardedPoints}</span>
              </div>
              <div class="score-line"><span>Chiusura</span><span class="val">${e.closureBonus > 0 ? '+' : ''}${e.closureBonus}</span></div>
              <div class="score-line"><span>Bonus Burraco</span><span class="val">${e.burracoBonus > 0 ? '+' : ''}${e.burracoBonus}</span></div>
              <div class="score-line"><span>Carte calate</span><span class="val">${e.meldCardPoints > 0 ? '+' : ''}${e.meldCardPoints}</span></div>
              <div class="score-line"><span>Carte in mano</span><span class="val">${e.handPenalty}</span></div>
              ${e.noPotPenalty !== 0 ? `<div class="score-line"><span>Penalità pozzetto</span><span class="val">${e.noPotPenalty}</span></div>` : ''}
              ${e.isAlliedSplit ? `<div class="split-note">Totale coppia ${e.rawTeamTotal} ÷ 2 (alleanza 3P)</div>` : ''}
            </div>
          `).join('')}
        </div>
        <div class="modal-actions">
          ${!summary.matchFinished ? '<button class="btn btn-outline btn-sm" data-action="leave">Esci</button>' : ''}
          ${!summary.matchFinished
            ? '<button class="btn btn-gold btn-sm" data-action="next-round">Prossima Smazzata</button>'
            : '<button class="btn btn-gold btn-sm" data-action="leave">Torna alla Home</button>'}
        </div>
      </div>
    </div>
  `;
}

function renderGameTable() {
  const g = state.game;
  if (!g) return renderHome();

  const me = g.players.find((p) => p.playerId === g.viewerPlayerId);
  const myTeam = me ? g.teams.find((t) => t.teamId === me.teamId) : null;
  const otherTeams = g.teams.filter((t) => t.teamId !== myTeam?.teamId);
  const opponents = g.players.filter((p) => p.playerId !== g.viewerPlayerId);
  const isMyTurn = g.currentPlayerId === g.viewerPlayerId;
  const canDraw = isMyTurn && g.phase === 'WAITING_DRAW';
  const canPlay = isMyTurn && g.phase === 'PLAYING';
  const selCount = state.selectedCardIds.size;
  const canPlayMeld = canPlay && selCount >= 3;
  const canDiscard = canPlay && selCount === 1;
  const canAttach = canPlay && selCount > 0;
  const topDiscard = g.discardPile.length > 0 ? g.discardPile[g.discardPile.length - 1] : null;
  const mode = modeInfo(g.mode);

  const scoreSummary = g.mode === 'THREE_PLAYERS'
    ? g.players.map((p) => `${p.name.slice(0, 7)}: ${p.individualScore}`).join(' | ')
    : g.teams.map((t) => `${t.name.slice(0, 12)}: ${t.matchScore}`).join(' | ');

  const currentName = g.players.find((p) => p.playerId === g.currentPlayerId)?.name || '';
  const hint = !isMyTurn
    ? `Turno di ${currentName}...`
    : g.phase === 'WAITING_DRAW'
      ? 'Tocca il Tallone o gli Scarti per pescare'
      : selCount === 0
        ? 'Seleziona carte per calare, attaccare o 1 carta per scartare'
        : selCount >= 3
          ? 'Premi "Cala" o tocca un tuo gioco per attaccare'
          : selCount === 1
            ? 'Premi "Scarta" oppure tocca un tuo gioco per attaccare'
            : `${selCount} carte selezionate`;

  const soloPlayer = g.threePlayerSoloPlayerId
    ? g.players.find((p) => p.playerId === g.threePlayerSoloPlayerId)
    : null;

  const sortedHand = getSortedHand();

  return `
    <div class="screen screen-table">
      <div class="hud">
        <div class="hud-info">
          <div class="hud-title">${esc(mode.short)} • Smazzata ${g.roundNumber}</div>
          <div class="hud-scores">${esc(scoreSummary)}</div>
        </div>
        ${(g.phase === 'WAITING_DRAW' || g.phase === 'PLAYING')
          ? `<span class="timer-badge ${g.turnSecondsRemaining <= 10 ? 'urgent' : ''}">${g.turnSecondsRemaining}s</span>`
          : ''}
        <button class="btn-icon" data-action="toggle-chat" aria-label="Chat rapida">💬</button>
        <button class="btn-icon" data-action="leave" aria-label="Esci">⎋</button>
        ${state.chatOpen ? `
          <div class="chat-popover">
            ${QUICK_PHRASES.map((p) => `<button class="chat-option" data-action="send-chat" data-msg="${esc(p)}">${esc(p)}</button>`).join('')}
          </div>
        ` : ''}
      </div>

      <div class="opponents-row">
        ${opponents.map((p) => {
          const isCurrent = p.playerId === g.currentPlayerId;
          const isPartner = Boolean(myTeam && p.teamId === myTeam.teamId);
          const isSolo3P = g.mode === 'THREE_PLAYERS' && g.threePlayerSoloPlayerId === p.playerId;
          const role = isSolo3P
            ? 'SOLO 18'
            : (g.mode === 'THREE_PLAYERS' && g.threePlayerSoloPlayerId && isPartner)
              ? 'ALLEATO'
              : (g.mode === 'THREE_PLAYERS' && g.threePlayerSoloPlayerId)
                ? 'ALLEATO 11'
                : isPartner ? 'COMPAGNO' : 'AVVERSARIO';
          return `
            <div class="opponent-badge ${isCurrent ? 'active' : ''}">
              <div>
                <div class="opp-role ${isPartner ? 'partner' : ''}">${role}</div>
                <div class="opp-name">${esc(p.name)}</div>
              </div>
              <span class="opp-count">${p.cardCount}</span>
            </div>
          `;
        }).join('')}
      </div>

      <div class="table-center">
        <div class="piles-panel">
          <div class="pile-slot">
            <div class="card-back ${canDraw ? 'clickable' : ''}" ${canDraw ? 'data-action="draw-deck"' : ''}>
              <div class="card-back-inner">
                <span class="card-back-count">${g.drawPileCount}</span>
                <span class="card-back-label">Mazzo</span>
              </div>
            </div>
            <span class="pile-label">Tallone</span>
          </div>

          <div class="pile-slot">
            <span class="field-label" style="margin:0">Pozzetti</span>
            ${g.remainingPotSizes.length === 0
              ? '<span class="pile-label">Tutti presi</span>'
              : `<div class="pots-chips">${g.remainingPotSizes.map((sz) => `<span class="pot-chip ${sz === 18 ? 'solo-18' : ''}">${sz}</span>`).join('')}</div>`}
            ${soloPlayer ? `<span class="solo-tag">Solo: ${esc(soloPlayer.name)}</span>` : ''}
          </div>

          <div class="pile-slot">
            ${topDiscard ? `
              <div class="discard-wrap ${canDraw ? 'clickable' : ''}" ${canDraw ? 'data-action="draw-discard"' : ''}>
                ${renderCardHtml(topDiscard, { pileTop: true })}
                <span class="discard-count-badge ${canDraw ? 'active' : ''}">${g.discardPile.length}</span>
              </div>
            ` : '<div class="empty-discard">Vuoto</div>'}
            <span class="pile-label">Scarti</span>
          </div>
        </div>

        ${otherTeams.map((t) => renderMeldSection(`Giochi: ${t.name}${t.tookPot ? ' (Pozzetto preso)' : ''}`, t, false)).join('')}
        ${myTeam ? renderMeldSection(`I tuoi giochi (${myTeam.name})${myTeam.tookPot ? ' • Pozzetto preso' : ''}`, myTeam, canAttach) : ''}
      </div>

      <div class="hint-banner ${isMyTurn ? 'my-turn' : ''}">${esc(hint)}</div>

      <div class="action-bar">
        <button class="btn btn-gold btn-grow" data-action="play-meld" ${canPlayMeld ? '' : 'disabled'}>Cala</button>
        <button class="btn btn-danger btn-grow" data-action="discard" ${canDiscard ? '' : 'disabled'}>Scarta</button>
        ${selCount > 0 ? '<button class="btn btn-outline btn-tool" data-action="clear-sel" aria-label="Deseleziona">✕</button>' : ''}
        <button class="btn btn-outline btn-tool" data-action="toggle-sort">Ord: ${state.sortMode === 'SUIT' ? 'Seme' : 'Valore'}</button>
      </div>

      <div class="hand-tray">
        ${sortedHand.map((c) => renderCardHtml(c, { selected: state.selectedCardIds.has(c.id), selectable: true })).join('')}
      </div>

      ${(g.lastRoundSummary && (g.phase === 'ROUND_OVER' || g.phase === 'MATCH_OVER'))
        ? renderSummaryModal(g.lastRoundSummary)
        : ''}
    </div>
  `;
}

function render() {
  const root = document.getElementById('app');
  if (!root) return;

  // Preserve hand/table scroll offsets across re-renders
  const handTray = root.querySelector('.hand-tray');
  const tableCenter = root.querySelector('.table-center');
  const handScrollLeft = handTray ? handTray.scrollLeft : 0;
  const tableScrollTop = tableCenter ? tableCenter.scrollTop : 0;

  let html = '';
  switch (state.screen) {
    case 'HOME': html = renderHome(); break;
    case 'MATCHMAKING': html = renderMatchmaking(); break;
    case 'ROOM_LOBBY': html = renderLobby(); break;
    case 'GAME_TABLE': html = renderGameTable(); break;
  }
  root.innerHTML = html;

  const newHandTray = root.querySelector('.hand-tray');
  const newTableCenter = root.querySelector('.table-center');
  if (newHandTray) newHandTray.scrollLeft = handScrollLeft;
  if (newTableCenter) newTableCenter.scrollTop = tableScrollTop;
}

document.addEventListener('input', (e) => {
  if (e.target.id === 'nickname-input') {
    state.nickname = e.target.value.slice(0, 18);
    localStorage.setItem('burraco_nickname', state.nickname);
  } else if (e.target.id === 'join-code-input') {
    state.joinCode = e.target.value.toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 6);
    e.target.value = state.joinCode;
  }
});

document.addEventListener('click', (e) => {
  const el = e.target.closest('[data-action]');
  if (!el) {
    if (state.chatOpen && !e.target.closest('.chat-popover')) {
      state.chatOpen = false;
      render();
    }
    return;
  }

  const action = el.dataset.action;
  switch (action) {
    case 'install-pwa':
      if (state.installPrompt) {
        state.installPrompt.prompt();
        state.installPrompt.userChoice.finally(() => {
          state.installPrompt = null;
          render();
        });
      }
      break;

    case 'select-mode':
      state.selectedMode = el.dataset.mode;
      render();
      break;

    case 'select-score':
      state.selectedTargetScore = Number(el.dataset.score);
      render();
      break;

    case 'quick-match':
      state.pendingAutoFillBots = false;
      state.screen = 'MATCHMAKING';
      state.matchmaking = {
        mode: state.selectedMode,
        waitingCount: 1,
        neededCount: modeInfo(state.selectedMode).count
      };
      render();
      connectAndRun(() => {
        sendRaw({ type: 'join_matchmaking', mode: state.selectedMode, targetScore: state.selectedTargetScore });
      });
      break;

    case 'cancel-matchmaking':
      sendRaw({ type: 'leave_matchmaking' });
      state.screen = 'HOME';
      state.matchmaking = null;
      render();
      break;

    case 'create-room':
      state.pendingAutoFillBots = false;
      connectAndRun(() => {
        sendRaw({ type: 'create_room', mode: state.selectedMode, targetScore: state.selectedTargetScore });
      });
      break;

    case 'play-bots':
      state.pendingAutoFillBots = true;
      connectAndRun(() => {
        sendRaw({ type: 'create_room', mode: state.selectedMode, targetScore: state.selectedTargetScore });
      });
      break;

    case 'join-room': {
      const code = (state.joinCode || state.inviteCodeFromUrl || '').trim().toUpperCase();
      if (code.length < 4) {
        showToast('Inserisci un codice stanza valido');
        return;
      }
      state.pendingAutoFillBots = false;
      connectAndRun(() => {
        sendRaw({ type: 'join_room', roomCode: code });
      });
      break;
    }

    case 'copy-code':
      if (state.room && navigator.clipboard) {
        navigator.clipboard.writeText(state.room.roomCode)
          .then(() => showToast(`Codice ${state.room.roomCode} copiato!`))
          .catch(() => showToast(`Codice: ${state.room.roomCode}`));
      }
      break;

    case 'copy-link':
      if (state.room) {
        const link = `${window.location.origin}/?join=${state.room.roomCode}`;
        if (navigator.clipboard) {
          navigator.clipboard.writeText(link)
            .then(() => showToast('Link di invito copiato!'))
            .catch(() => showToast(link));
        } else {
          showToast(link);
        }
      }
      break;

    case 'swap-seat':
      sendRaw({ type: 'swap_seat', targetSeatIndex: Number(el.dataset.seat) });
      break;

    case 'start-room':
      sendRaw({ type: 'start_room' });
      break;

    case 'fill-bots':
      sendRaw({ type: 'fill_bots_and_start' });
      break;

    case 'leave':
      state.pendingAutoFillBots = false;
      state.chatOpen = false;
      if (ws && ws.readyState === WebSocket.OPEN) {
        sendRaw({ type: 'leave_room' });
      }
      state.screen = 'HOME';
      state.room = null;
      state.game = null;
      state.matchmaking = null;
      state.selectedCardIds.clear();
      render();
      break;

    case 'toggle-chat':
      state.chatOpen = !state.chatOpen;
      render();
      break;

    case 'send-chat':
      state.chatOpen = false;
      sendRaw({ type: 'quick_chat', message: el.dataset.msg });
      render();
      break;

    case 'draw-deck':
      sendRaw({ type: 'game_action', action: { type: 'draw_deck' } });
      break;

    case 'draw-discard':
      sendRaw({ type: 'game_action', action: { type: 'draw_discard' } });
      break;

    case 'toggle-card': {
      const id = Number(el.dataset.cardId);
      if (state.selectedCardIds.has(id)) {
        state.selectedCardIds.delete(id);
      } else {
        state.selectedCardIds.add(id);
      }
      render();
      break;
    }

    case 'clear-sel':
      state.selectedCardIds.clear();
      render();
      break;

    case 'toggle-sort':
      state.sortMode = state.sortMode === 'SUIT' ? 'RANK' : 'SUIT';
      render();
      break;

    case 'play-meld':
      sendRaw({
        type: 'game_action',
        action: { type: 'play_new_meld', cardIds: Array.from(state.selectedCardIds) }
      });
      break;

    case 'attach-meld':
      sendRaw({
        type: 'game_action',
        action: {
          type: 'add_to_meld',
          meldId: el.dataset.meldId,
          cardIds: Array.from(state.selectedCardIds)
        }
      });
      break;

    case 'discard': {
      const ids = Array.from(state.selectedCardIds);
      if (ids.length === 1) {
        sendRaw({ type: 'game_action', action: { type: 'discard', cardId: ids[0] } });
      }
      break;
    }

    case 'next-round':
      sendRaw({ type: 'next_round' });
      break;
  }
});

window.addEventListener('beforeinstallprompt', (e) => {
  e.preventDefault();
  state.installPrompt = e;
  if (state.screen === 'HOME') render();
});

if ('serviceWorker' in navigator) {
  window.addEventListener('load', () => {
    navigator.serviceWorker.register('/sw.js').catch(() => {});
  });
}

render();
