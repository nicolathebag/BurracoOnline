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
  { id: 'ONE_VS_ONE', title: '1 vs 1', short: '1v1', count: 2, sub: '2 pozzetti da 11' },
  { id: 'TWO_VS_TWO', title: '2 vs 2', short: '2v2', count: 4, sub: 'A coppie' },
  { id: 'THREE_PLAYERS', title: '3 Giocatori', short: '3P', count: 3, sub: 'FIBUR 18+11' }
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

function isCurrentlyFullscreen() {
  return Boolean(document.fullscreenElement || document.webkitFullscreenElement);
}

function isFullscreenSupported() {
  const el = document.documentElement;
  return Boolean(el.requestFullscreen || el.webkitRequestFullscreen);
}

function isStandalonePwa() {
  return window.matchMedia?.('(display-mode: standalone)').matches || window.navigator.standalone === true;
}

const state = {
  screen: 'HOME', // HOME | MATCHMAKING | ROOM_LOBBY | GAME_TABLE
  mobileTab: 'TABLES', // TABLES | PLAY
  nickname: localStorage.getItem('burraco_nickname') || 'Giocatore',
  playerId: localStorage.getItem('burraco_player_id') || null,
  selectedMode: 'ONE_VS_ONE',
  selectedTargetScore: 1005,
  tableNameInput: '',
  tableIsPublic: true,
  lobbyFilterMode: 'ALL',
  openTables: [],
  joinCode: initialJoin,
  inviteCodeFromUrl: initialJoin,
  invitePreview: null, // null | { ...OpenTableInfo } | 'not_found'
  connectionStatus: 'disconnected',
  matchmaking: null,
  room: null,
  game: null,
  selectedCardIds: new Set(),
  sortMode: 'SUIT',
  chatOpen: false,
  toast: null,
  installPrompt: null,
  pendingAutoFillBots: false,
  isFullscreen: isCurrentlyFullscreen()
};

let ws = null;
let toastTimer = null;
let slowConnectTimer = null;
let reconnectTimer = null;
let pendingActionAfterOpen = null;
let manualClose = false;

function esc(value) {
  return String(value ?? '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;');
}

function initialsOf(name) {
  const parts = String(name || '?').trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return '?';
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return (parts[0][0] + parts[1][0]).toUpperCase();
}

function avatarColorClass(name) {
  let hash = 0;
  const s = String(name || '');
  for (let i = 0; i < s.length; i++) {
    hash = (hash * 31 + s.charCodeAt(i)) | 0;
  }
  return `c${Math.abs(hash) % 5}`;
}

function formatClock(seconds) {
  const s = Math.max(0, Number(seconds) || 0);
  const mins = Math.floor(s / 60);
  const rem = s % 60;
  return `${mins}:${String(rem).padStart(2, '0')}`;
}

function modeInfo(modeId) {
  return MODES.find((m) => m.id === modeId) || MODES[0];
}

function wsUrl() {
  const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  return `${proto}//${window.location.host}/ws`;
}

function getInviteUrl(roomCode) {
  return `${window.location.origin}/?join=${encodeURIComponent(roomCode)}`;
}

function clearJoinParamFromUrl() {
  state.inviteCodeFromUrl = '';
  state.invitePreview = null;
  if (window.location.search.includes('join=')) {
    window.history.replaceState({}, '', window.location.pathname);
  }
}

function copyTextReliable(text, successMsg) {
  if (navigator.clipboard && window.isSecureContext) {
    navigator.clipboard.writeText(text)
      .then(() => showToast(successMsg))
      .catch(() => fallbackCopyText(text, successMsg));
  } else {
    fallbackCopyText(text, successMsg);
  }
}

function fallbackCopyText(text, successMsg) {
  const ta = document.createElement('textarea');
  ta.value = text;
  ta.style.position = 'fixed';
  ta.style.opacity = '0';
  document.body.appendChild(ta);
  ta.focus();
  ta.select();
  try {
    document.execCommand('copy');
    showToast(successMsg);
  } catch {
    showToast(text);
  } finally {
    document.body.removeChild(ta);
  }
}

function shareInviteLink(room) {
  const url = getInviteUrl(room.roomCode);
  const title = room.tableName || `Tavolo ${room.roomCode}`;
  const text = `Siediti al mio tavolo di Burraco Online (${modeInfo(room.mode).short}): ${title}`;
  if (navigator.share) {
    navigator.share({ title: 'Burraco Online', text, url })
      .catch((err) => {
        if (err && err.name !== 'AbortError') {
          copyTextReliable(url, 'Link di invito copiato!');
        }
      });
  } else {
    copyTextReliable(url, 'Link di invito copiato!');
  }
}

function loadInvitePreview(code) {
  if (!code) return;
  fetch(`/api/tables/${encodeURIComponent(code)}`)
    .then((res) => (res.ok ? res.json() : 'not_found'))
    .then((data) => {
      if (state.inviteCodeFromUrl === code) {
        state.invitePreview = data;
        if (state.screen === 'HOME') render();
      }
    })
    .catch(() => {
      // Keep invite card usable even if preview fetch fails transiently
    });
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

async function toggleFullscreen() {
  try {
    if (isCurrentlyFullscreen()) {
      if (document.exitFullscreen) {
        await document.exitFullscreen();
      } else if (document.webkitExitFullscreen) {
        document.webkitExitFullscreen();
      }
      return;
    }

    if (isFullscreenSupported()) {
      const el = document.documentElement;
      if (el.requestFullscreen) {
        await el.requestFullscreen();
      } else if (el.webkitRequestFullscreen) {
        el.webkitRequestFullscreen();
      }
      return;
    }

    if (isStandalonePwa()) {
      showToast('Sei già a schermo intero in modalità PWA');
    } else {
      showToast('Su iPhone tocca Condividi → Aggiungi alla schermata Home per lo schermo intero');
    }
  } catch {
    showToast('Impossibile attivare lo schermo intero');
  }
}

function handleFullscreenChange() {
  state.isFullscreen = isCurrentlyFullscreen();
  render();
}

document.addEventListener('fullscreenchange', handleFullscreenChange);
document.addEventListener('webkitfullscreenchange', handleFullscreenChange);

function sendRaw(obj) {
  if (ws && ws.readyState === WebSocket.OPEN) {
    ws.send(JSON.stringify(obj));
    return true;
  }
  return false;
}

function sendAuth() {
  const nick = state.nickname.trim() || 'Giocatore';
  state.nickname = nick;
  localStorage.setItem('burraco_nickname', nick);
  sendRaw({ type: 'auth', nickname: nick, existingPlayerId: state.playerId });
}

function ensureConnected(onOpenAction = null) {
  clearTimeout(reconnectTimer);
  manualClose = false;

  if (ws && ws.readyState === WebSocket.OPEN) {
    if (onOpenAction) {
      sendAuth();
      onOpenAction();
    }
    return;
  }

  if (onOpenAction) {
    pendingActionAfterOpen = onOpenAction;
  }
  if (ws && ws.readyState === WebSocket.CONNECTING) {
    return;
  }

  state.connectionStatus = 'connecting';
  render();

  clearTimeout(slowConnectTimer);
  slowConnectTimer = setTimeout(() => {
    if (state.connectionStatus === 'connecting' && pendingActionAfterOpen) {
      showToast('Connessione al server... (su Render Free il primo avvio richiede ~50s)');
    }
  }, 3000);

  const socket = new WebSocket(wsUrl());
  ws = socket;

  socket.onopen = () => {
    clearTimeout(slowConnectTimer);
    state.connectionStatus = 'connected';
    sendAuth();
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
      if (!manualClose) {
        reconnectTimer = setTimeout(() => ensureConnected(), 3500);
      }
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

    case 'open_tables':
      state.openTables = Array.isArray(msg.tables) ? msg.tables : [];
      if (state.screen === 'HOME') render();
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
      if (state.inviteCodeFromUrl) {
        clearJoinParamFromUrl();
      }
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
      sendRaw({ type: 'list_open_tables' });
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

function renderOpenTablesPanel() {
  const filtered = state.lobbyFilterMode === 'ALL'
    ? state.openTables
    : state.openTables.filter((t) => t.mode === state.lobbyFilterMode);

  const filters = [
    { id: 'ALL', label: 'Tutti' },
    { id: 'ONE_VS_ONE', label: '1v1' },
    { id: 'TWO_VS_TWO', label: '2v2' },
    { id: 'THREE_PLAYERS', label: '3P' }
  ];

  return `
    <div class="panel">
      <div class="panel-header">
        <h2 class="panel-title">Tavoli Aperti <span class="count-pill ${state.openTables.length ? '' : 'muted'}">${state.openTables.length}</span></h2>
        <button class="btn btn-outline btn-sm" data-action="refresh-tables">Aggiorna</button>
      </div>

      <div class="filter-row">
        ${filters.map((f) => `
          <button class="filter-pill ${state.lobbyFilterMode === f.id ? 'active' : ''}" data-action="filter-tables" data-filter="${f.id}">${f.label}</button>
        `).join('')}
      </div>

      ${filtered.length === 0 ? `
        <div class="empty-lobby">
          <div class="empty-lobby-title">Nessun tavolo in attesa</div>
          <div class="empty-lobby-sub">Crea un tavolo pubblico qui a fianco e aspetta che gli ospiti si siedano!</div>
        </div>
      ` : `
        <div class="tables-list">
          ${filtered.map((t) => {
            const m = modeInfo(t.mode);
            const dots = Array.from({ length: t.maxPlayers }, (_, i) =>
              `<span class="seat-dot ${i < t.seatedCount ? 'filled' : ''}"></span>`
            ).join('');
            return `
              <div class="table-row">
                <div class="avatar-sq ${avatarColorClass(t.hostName)}">${esc(initialsOf(t.hostName))}</div>
                <div class="table-row-info">
                  <div class="table-row-name">${esc(t.tableName)}</div>
                  <div class="table-row-meta">
                    <span class="mode-badge">${esc(m.short)}</span>
                    <span>${t.targetScore} pt</span>
                    <span class="seat-dots" title="${t.seatedCount}/${t.maxPlayers} giocatori">${dots}</span>
                    <span>${t.seatedCount}/${t.maxPlayers}</span>
                  </div>
                </div>
                <button class="btn btn-primary btn-sm" data-action="join-open-table" data-code="${esc(t.roomCode)}">Siediti</button>
              </div>
            `;
          }).join('')}
        </div>
      `}
    </div>
  `;
}

function renderCreateTablePanel() {
  const mode = modeInfo(state.selectedMode);
  return `
    <div class="panel form-stack">
      <div class="panel-header" style="margin-bottom:0">
        <h2 class="panel-title">Gioca Online</h2>
      </div>

      <div>
        <label class="field-label" for="nickname-input">Il tuo Nickname</label>
        <input id="nickname-input" class="input" type="text" maxlength="18" value="${esc(state.nickname)}" placeholder="Il tuo nome" />
      </div>

      <div>
        <span class="field-label">Modalità</span>
        <div class="mode-grid">
          ${MODES.map((m) => `
            <button class="mode-tile ${state.selectedMode === m.id ? 'selected' : ''}" data-action="select-mode" data-mode="${m.id}">
              <div class="mode-tile-title">${esc(m.short)}</div>
              <div class="mode-tile-sub">${esc(m.sub)}</div>
            </button>
          `).join('')}
        </div>
      </div>

      <div>
        <span class="field-label">Traguardo punti</span>
        <div class="seg-row">
          ${[1005, 2005].map((pt) => `
            <button class="seg-btn ${state.selectedTargetScore === pt ? 'selected' : ''}" data-action="select-score" data-score="${pt}">${pt} pt</button>
          `).join('')}
        </div>
      </div>

      <div>
        <label class="field-label" for="table-name-input">Nome tavolo (opzionale)</label>
        <input id="table-name-input" class="input" type="text" maxlength="28" value="${esc(state.tableNameInput)}" placeholder="Es. Tavolo di ${esc(state.nickname)}" />
      </div>

      <div>
        <span class="field-label">Visibilità tavolo</span>
        <div class="seg-row">
          <button class="seg-btn ${state.tableIsPublic ? 'selected' : ''}" data-action="set-visibility" data-public="true">Pubblico (in lobby + link)</button>
          <button class="seg-btn ${!state.tableIsPublic ? 'selected' : ''}" data-action="set-visibility" data-public="false">Solo tramite link</button>
        </div>
      </div>

      <button class="btn btn-primary btn-full" data-action="create-room">
        Crea Tavolo (${esc(mode.short)})
      </button>

      <button class="btn btn-secondary btn-full" data-action="quick-match">
        Partita Veloce (${esc(mode.short)})
      </button>

      <button class="btn btn-outline btn-full" data-action="play-bots">
        Gioca Subito vs Bot (${esc(mode.short)})
      </button>

      <hr class="divider" />

      <div class="join-row">
        <input id="join-code-input" class="input" type="text" maxlength="6" value="${esc(state.joinCode)}" placeholder="CODICE" />
        <button class="btn btn-secondary" data-action="join-room">Entra</button>
      </div>
    </div>
  `;
}

function renderInviteCard() {
  const code = state.inviteCodeFromUrl;
  if (!code) return '';
  const preview = state.invitePreview;
  if (preview === 'not_found') {
    return `
      <div class="invite-card not-found">
        <div class="invite-card-head">
          <div>
            <div class="invite-card-title">Tavolo ${esc(code)} non trovato o già iniziato</div>
            <div class="invite-card-meta">Chiedi un nuovo link all'host oppure scegli un tavolo aperto qui sotto.</div>
          </div>
        </div>
        <div class="invite-card-actions">
          <button class="btn btn-outline btn-sm" data-action="dismiss-invite">Chiudi</button>
        </div>
      </div>
    `;
  }

  const hasInfo = preview && typeof preview === 'object';
  const m = hasInfo ? modeInfo(preview.mode) : null;
  const hostName = hasInfo ? preview.hostName : 'Host';

  return `
    <div class="invite-card">
      <div class="invite-card-head">
        <div class="avatar-sq ${avatarColorClass(hostName)}">${esc(initialsOf(hostName))}</div>
        <div style="min-width:0;flex:1">
          <div class="invite-card-title">${hasInfo ? esc(preview.tableName) : `Invito al tavolo ${esc(code)}`}</div>
          <div class="invite-card-meta">
            ${hasInfo ? `
              <span class="mode-badge">${esc(m.short)}</span>
              <span>${preview.targetScore} pt</span>
              <span>${preview.seatedCount}/${preview.maxPlayers} seduti</span>
              <span>Host: ${esc(preview.hostName)}</span>
            ` : `<span>Codice tavolo: <strong>${esc(code)}</strong></span>`}
          </div>
        </div>
      </div>
      <div class="invite-card-actions">
        <input id="invite-nickname-input" class="input" type="text" maxlength="18" value="${esc(state.nickname)}" placeholder="Il tuo nickname" />
        <button class="btn btn-primary" data-action="join-invite">Siediti al Tavolo</button>
        <button class="btn btn-outline btn-sm" data-action="dismiss-invite">Ignora</button>
      </div>
    </div>
  `;
}

function renderHome() {
  const statusLabel = {
    connected: 'Online',
    connecting: 'Connessione...',
    error: 'Errore rete',
    disconnected: 'Offline'
  }[state.connectionStatus] || 'Offline';

  return `
    <div class="shell">
      <aside class="sidebar">
        <div class="sidebar-brand">
          <img class="brand-icon" src="/icons/icon-192.png" alt="Burraco" />
          <div>
            <div class="brand-wordmark">Burraco<span>.it</span></div>
            <div class="brand-sub">FIBUR 18+11</div>
          </div>
        </div>

        <button class="nav-btn active" data-action="set-tab" data-tab="TABLES">
          <span>Tavoli Aperti</span>
          <span class="count-pill ${state.openTables.length ? '' : 'muted'}">${state.openTables.length}</span>
        </button>
        <button class="nav-btn" data-action="set-tab" data-tab="PLAY">
          <span>Crea Tavolo</span>
        </button>
        <button class="nav-btn" data-action="quick-match">
          <span>Partita Veloce</span>
        </button>
        <button class="nav-btn" data-action="play-bots">
          <span>Gioca vs Bot</span>
        </button>

        <div class="sidebar-spacer"></div>

        <div class="sidebar-user">
          <div class="avatar-sq sm ${avatarColorClass(state.nickname)}">${esc(initialsOf(state.nickname))}</div>
          <div style="min-width:0">
            <div class="sidebar-user-name">${esc(state.nickname)}</div>
            <div class="sidebar-user-status"><span class="conn-dot ${state.connectionStatus}"></span>${statusLabel}</div>
          </div>
        </div>

        <button class="nav-btn ${state.isFullscreen ? 'active' : ''}" data-action="toggle-fullscreen">
          <span>${state.isFullscreen ? '⤡ Esci Schermo Intero' : '⛶ Schermo Intero'}</span>
        </button>
        ${state.installPrompt ? '<button class="nav-btn" data-action="install-pwa"><span>⬇ Installa PWA</span></button>' : ''}
      </aside>

      <header class="mobile-topbar">
        <div class="brand-left">
          <img class="brand-icon" src="/icons/icon-192.png" alt="Burraco" />
          <div>
            <div class="brand-wordmark">Burraco<span>.it</span></div>
            <div class="brand-sub"><span class="conn-dot ${state.connectionStatus}"></span> ${statusLabel}</div>
          </div>
        </div>
        <div class="brand-actions">
          <button class="btn ${state.isFullscreen ? 'btn-primary' : 'btn-outline'} btn-sm" data-action="toggle-fullscreen" aria-label="Schermo intero">${state.isFullscreen ? '⤡ Esci' : '⛶ Full'}</button>
          ${state.installPrompt ? '<button class="btn btn-secondary btn-sm" data-action="install-pwa">Installa</button>' : ''}
        </div>
      </header>

      <nav class="mobile-tabs">
        <button class="mobile-tab ${state.mobileTab === 'TABLES' ? 'active' : ''}" data-action="set-tab" data-tab="TABLES">
          Tavoli Aperti (${state.openTables.length})
        </button>
        <button class="mobile-tab ${state.mobileTab === 'PLAY' ? 'active' : ''}" data-action="set-tab" data-tab="PLAY">
          Crea / Gioca
        </button>
      </nav>

      <main class="stage">
        ${renderInviteCard()}

        <div class="hub-grid">
          <div class="hub-col ${state.mobileTab === 'TABLES' ? '' : 'mobile-hidden'}">
            ${renderOpenTablesPanel()}
          </div>
          <div class="hub-col ${state.mobileTab === 'PLAY' ? '' : 'mobile-hidden'}">
            ${renderCreateTablePanel()}
          </div>
        </div>
      </main>
    </div>
  `;
}

function renderMatchmaking() {
  const mm = state.matchmaking;
  const m = modeInfo(mm?.mode || state.selectedMode);
  return `
    <div class="centered-screen">
      <div class="panel mm-card">
        <div class="spinner"></div>
        <h2 class="modal-title">Ricerca giocatori...</h2>
        <p class="modal-sub">Modalità: ${esc(m.title)}</p>
        <p class="info-text">${mm ? mm.waitingCount : 1} / ${mm ? mm.neededCount : m.count} pronti in coda</p>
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
  const displayName = room.tableName || `Tavolo ${room.roomCode}`;

  return `
    <div class="shell">
      <main class="stage">
        <div class="lobby-wrap">
          <div class="lobby-header">
            <button class="btn-icon" data-action="leave" aria-label="Esci">←</button>
            <div>
              <h2 class="lobby-title">${esc(displayName)}</h2>
              <p class="lobby-sub">${esc(m.title)} • Traguardo ${room.targetScore} pt</p>
            </div>
            <button class="btn-icon push-right ${state.isFullscreen ? 'active' : ''}" data-action="toggle-fullscreen" title="Schermo intero" aria-label="Schermo intero">${state.isFullscreen ? '⤡' : '⛶'}</button>
          </div>

          <div class="panel room-code-card">
            <div style="flex:1;min-width:180px">
              <div style="margin-bottom:6px">
                <span class="visibility-badge ${room.isPublic ? '' : 'private'}">
                  ${room.isPublic ? 'Tavolo Pubblico — visibile in lobby e via link' : 'Tavolo Privato — accessibile solo tramite link/codice'}
                </span>
              </div>
              <div class="field-label" style="margin-bottom:2px">Codice Tavolo</div>
              <div class="room-code-value">${esc(room.roomCode)}</div>
            </div>
            <div class="share-link-section">
              <div class="field-label" style="margin-bottom:0">Link di invito condivisibile</div>
              <div class="share-link-box">${esc(getInviteUrl(room.roomCode))}</div>
              <div class="share-actions-row">
                <button class="btn btn-primary btn-sm" data-action="share-link">Condividi Link</button>
                <button class="btn btn-secondary btn-sm" data-action="copy-link">Copia Link</button>
                <button class="btn btn-outline btn-sm" data-action="copy-code">Copia Codice</button>
              </div>
            </div>
          </div>

          <div class="panel">
            <div class="panel-header" style="margin-bottom:10px">
              <h3 class="panel-title" style="font-size:15px">Giocatori seduti</h3>
              <span class="count-pill ${isFull ? '' : 'muted'}">${room.seats.filter((s) => s.playerId).length}/${room.seats.length}</span>
            </div>

            ${room.mode === 'TWO_VS_TWO'
              ? '<p class="info-text" style="margin-bottom:10px">Tocca un posto libero per scegliere la squadra (Squadra A o Squadra B).</p>'
              : room.mode === 'THREE_PLAYERS'
                ? '<p class="info-text" style="margin-bottom:10px">Regola ufficiale FIBUR: pozzetto da 18 carte per chi esaurisce per primo e alleanza tra gli altri due.</p>'
                : ''}

            <div class="seats-list">
              ${room.seats.map((seat) => {
                const isMe = seat.playerId === state.playerId;
                const occupied = Boolean(seat.playerId);
                const status = seat.isBot ? 'BOT' : (seat.connected ? 'ONLINE' : 'OFFLINE');
                return `
                  <button class="seat-card ${isMe ? 'me' : ''}" data-action="swap-seat" data-seat="${seat.seatIndex}" ${isMe ? 'disabled' : ''}>
                    <div class="avatar-sq sm ${occupied ? avatarColorClass(seat.name) : ''}" style="${occupied ? '' : 'background:var(--bg-panel);color:var(--text-muted);border:1px dashed var(--border)'}">
                      ${occupied ? esc(initialsOf(seat.name)) : '+'}
                    </div>
                    <div class="seat-meta">
                      <div class="seat-team">${esc(seat.teamLabel)}</div>
                      <div class="seat-name ${occupied ? '' : 'empty'}">
                        ${occupied ? `${esc(seat.name)}${isMe ? ' (Tu)' : ''}` : 'In attesa di un ospite...'}
                      </div>
                    </div>
                    ${occupied ? `<span class="seat-status ${seat.connected ? '' : 'offline'}">${status}</span>` : ''}
                  </button>
                `;
              }).join('')}
            </div>
          </div>

          <div class="lobby-footer">
            ${isHost ? `
              <button class="btn btn-primary btn-full" data-action="start-room" ${isFull ? '' : 'disabled'}>
                Inizia Partita
              </button>
              ${!isFull ? `
                <button class="btn btn-secondary btn-full" data-action="fill-bots">
                  Riempi posti vuoti con Bot e Inizia
                </button>
              ` : ''}
            ` : '<p class="info-text" style="text-align:center">In attesa che l\'host avvii la partita...</p>'}
          </div>
        </div>
      </main>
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
      ? 'Mazzo esaurito (nessuna chiusura)'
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
            ? '<button class="btn btn-primary btn-sm" data-action="next-round">Prossima Smazzata</button>'
            : '<button class="btn btn-primary btn-sm" data-action="leave">Torna alla Lobby</button>'}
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
    ? g.players.map((p) => `${p.name.slice(0, 8)}: ${p.individualScore}`).join(' | ')
    : g.teams.map((t) => `${t.name.slice(0, 12)}: ${t.matchScore}`).join(' | ');

  const currentName = g.players.find((p) => p.playerId === g.currentPlayerId)?.name || '';
  const hint = !isMyTurn
    ? `Turno di ${currentName}...`
    : g.phase === 'WAITING_DRAW'
      ? 'Tocca il Mazzo o gli Scarti per pescare'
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
  const showClock = g.phase === 'WAITING_DRAW' || g.phase === 'PLAYING';
  const myClockClass = isMyTurn ? (g.turnSecondsRemaining <= 10 ? 'urgent' : 'active') : '';

  return `
    <div class="table-screen">
      <div class="hud">
        <div class="hud-info">
          <div class="hud-title">${esc(mode.short)} • Smazzata ${g.roundNumber}</div>
          <div class="hud-scores">${esc(scoreSummary)}</div>
        </div>
        <button class="btn-icon ${state.isFullscreen ? 'active' : ''}" data-action="toggle-fullscreen" title="Schermo intero" aria-label="Schermo intero">${state.isFullscreen ? '⤡' : '⛶'}</button>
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
          const oppClockClass = isCurrent ? (g.turnSecondsRemaining <= 10 ? 'urgent' : 'active') : '';
          return `
            <div class="player-strip ${isCurrent ? 'active' : ''}">
              <div class="avatar-sq sm ${avatarColorClass(p.name)}">${esc(initialsOf(p.name))}</div>
              <div class="opp-meta">
                <div class="opp-role ${isPartner ? 'partner' : ''}">${role}</div>
                <div class="opp-name">${esc(p.name)}</div>
              </div>
              <span class="opp-count">${p.cardCount}</span>
              ${(showClock && isCurrent) ? `<span class="clock-box ${oppClockClass}">${formatClock(g.turnSecondsRemaining)}</span>` : ''}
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
            <span class="pile-label">Mazzo</span>
          </div>

          <div class="pile-slot">
            <span class="field-label" style="margin:0;color:#e8f0e4">Pozzetti</span>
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

      <div class="status-bar">
        <div class="hint-banner ${isMyTurn ? 'my-turn' : ''}">${esc(hint)}</div>
        ${(showClock && isMyTurn) ? `<span class="clock-box ${myClockClass}">${formatClock(g.turnSecondsRemaining)}</span>` : ''}
      </div>

      <div class="action-bar">
        <button class="btn btn-primary btn-grow" data-action="play-meld" ${canPlayMeld ? '' : 'disabled'}>Cala</button>
        <button class="btn btn-danger btn-grow" data-action="discard" ${canDiscard ? '' : 'disabled'}>Scarta</button>
        ${selCount > 0 ? '<button class="btn btn-outline btn-tool" data-action="clear-sel" aria-label="Deseleziona">✕</button>' : ''}
        <button class="btn btn-secondary btn-tool" data-action="toggle-sort">Ord: ${state.sortMode === 'SUIT' ? 'Seme' : 'Valore'}</button>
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

  const handTray = root.querySelector('.hand-tray');
  const tableCenter = root.querySelector('.table-center');
  const stageEl = root.querySelector('.stage');
  const handScrollLeft = handTray ? handTray.scrollLeft : 0;
  const tableScrollTop = tableCenter ? tableCenter.scrollTop : 0;
  const stageScrollTop = stageEl ? stageEl.scrollTop : 0;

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
  const newStageEl = root.querySelector('.stage');
  if (newHandTray) newHandTray.scrollLeft = handScrollLeft;
  if (newTableCenter) newTableCenter.scrollTop = tableScrollTop;
  if (newStageEl) newStageEl.scrollTop = stageScrollTop;
}

document.addEventListener('input', (e) => {
  if (e.target.id === 'nickname-input' || e.target.id === 'invite-nickname-input') {
    state.nickname = e.target.value.slice(0, 18);
    localStorage.setItem('burraco_nickname', state.nickname);
  } else if (e.target.id === 'table-name-input') {
    state.tableNameInput = e.target.value.slice(0, 28);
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

    case 'toggle-fullscreen':
      toggleFullscreen();
      break;

    case 'set-tab':
      state.mobileTab = el.dataset.tab;
      render();
      break;

    case 'filter-tables':
      state.lobbyFilterMode = el.dataset.filter;
      render();
      break;

    case 'refresh-tables':
      ensureConnected(() => sendRaw({ type: 'list_open_tables' }));
      break;

    case 'select-mode':
      state.selectedMode = el.dataset.mode;
      render();
      break;

    case 'select-score':
      state.selectedTargetScore = Number(el.dataset.score);
      render();
      break;

    case 'set-visibility':
      state.tableIsPublic = el.dataset.public === 'true';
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
      ensureConnected(() => {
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
      ensureConnected(() => {
        sendRaw({
          type: 'create_room',
          mode: state.selectedMode,
          targetScore: state.selectedTargetScore,
          isPublic: state.tableIsPublic,
          tableName: state.tableNameInput.trim()
        });
      });
      break;

    case 'play-bots':
      state.pendingAutoFillBots = true;
      ensureConnected(() => {
        sendRaw({
          type: 'create_room',
          mode: state.selectedMode,
          targetScore: state.selectedTargetScore,
          isPublic: false,
          tableName: 'Partita vs Bot'
        });
      });
      break;

    case 'join-open-table': {
      const code = el.dataset.code;
      if (!code) return;
      state.pendingAutoFillBots = false;
      ensureConnected(() => sendRaw({ type: 'join_room', roomCode: code }));
      break;
    }

    case 'join-room': {
      const code = (state.joinCode || state.inviteCodeFromUrl || '').trim().toUpperCase();
      if (code.length < 4) {
        showToast('Inserisci un codice tavolo valido');
        return;
      }
      state.pendingAutoFillBots = false;
      ensureConnected(() => sendRaw({ type: 'join_room', roomCode: code }));
      break;
    }

    case 'join-invite': {
      const code = state.inviteCodeFromUrl;
      if (!code) return;
      state.pendingAutoFillBots = false;
      ensureConnected(() => sendRaw({ type: 'join_room', roomCode: code }));
      break;
    }

    case 'dismiss-invite':
      clearJoinParamFromUrl();
      state.joinCode = '';
      render();
      break;

    case 'share-link':
      if (state.room) shareInviteLink(state.room);
      break;

    case 'copy-code':
      if (state.room) {
        copyTextReliable(state.room.roomCode, `Codice ${state.room.roomCode} copiato!`);
      }
      break;

    case 'copy-link':
      if (state.room) {
        copyTextReliable(getInviteUrl(state.room.roomCode), 'Link di invito copiato!');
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
if (initialJoin) {
  loadInvitePreview(initialJoin);
}
ensureConnected();
