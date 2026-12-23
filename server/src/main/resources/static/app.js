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
const initialAuthError = urlParams.get('auth_error');
const initialAuthOk = urlParams.get('auth_ok');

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
  activeSection: 'HOME', // HOME | LEADERBOARD | PROFILE
  mobileTab: 'TABLES', // TABLES | PLAY | LEADERBOARD | PROFILE
  nickname: localStorage.getItem('burraco_nickname') || 'Giocatore',
  playerId: localStorage.getItem('burraco_player_id') || null,
  elo: 1200,
  provider: 'GUEST',
  avatarUrl: null,
  authenticated: false,
  profileData: null,
  recentMatches: [],
  authProviders: { google: false, facebook: false },
  leaderboard: [],
  leaderboardLoading: false,
  authTab: 'LOGIN', // LOGIN | REGISTER
  authEmail: '',
  authPassword: '',
  authNickname: '',
  authBusy: false,
  selectedMode: 'ONE_VS_ONE',
  selectedTargetScore: 1005,
  showAllDiscards: false,
  tableNameInput: '',
  tableIsPublic: true,
  lobbyFilterMode: 'ALL',
  openTables: [],
  serverResources: null,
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

// Transient per-render animation plan (cleared after each render consumes it)
let pendingAnim = createEmptyAnim();

function createEmptyAnim() {
  return {
    isDeal: false,
    enteredHandIds: new Set(),
    newMeldCardIds: new Set(),
    celebrateMeldIds: new Set(),
    newDiscardId: null,
    flights: []
  };
}

function resetPendingAnim() {
  pendingAnim = createEmptyAnim();
}

function collectMeldMaps(gameState) {
  const cardIds = new Set();
  const meldBurraco = new Map();
  for (const team of gameState?.teams || []) {
    for (const meld of team.melds || []) {
      meldBurraco.set(meld.id, meld.burracoType);
      for (const c of meld.cards || []) {
        cardIds.add(c.id);
      }
    }
  }
  return { cardIds, meldBurraco };
}

function computeGameAnimations(prev, next) {
  const plan = createEmptyAnim();
  if (!prev || prev.matchId !== next.matchId || prev.roundNumber !== next.roundNumber) {
    plan.isDeal = true;
    pendingAnim = plan;
    return;
  }

  // Hand additions
  const prevHandIds = new Set((prev.myHand || []).map((c) => c.id));
  for (const c of next.myHand || []) {
    if (!prevHandIds.has(c.id)) {
      plan.enteredHandIds.add(c.id);
    }
  }

  const prevDiscardCount = typeof prev.discardPileCount === 'number' ? prev.discardPileCount : (prev.discardPile || []).length;
  const nextDiscardCount = typeof next.discardPileCount === 'number' ? next.discardPileCount : (next.discardPile || []).length;
  const prevTop = (prev.discardPile || []).length > 0 ? prev.discardPile[prev.discardPile.length - 1] : null;
  const nextTop = (next.discardPile || []).length > 0 ? next.discardPile[next.discardPile.length - 1] : null;
  const potTaken = (next.remainingPotSizes || []).length < (prev.remainingPotSizes || []).length;
  const deckDrew = next.drawPileCount < prev.drawPileCount;
  const discardDrew = nextDiscardCount < prevDiscardCount;

  // My flight source
  if (plan.enteredHandIds.size > 0) {
    if (potTaken) {
      plan.flights.push({ fromSelector: '#pots-pile', toSelector: '.hand-tray', isBack: true });
    } else if (deckDrew) {
      plan.flights.push({ fromSelector: '#deck-pile', toSelector: '.hand-tray', isBack: true });
    } else if (discardDrew && prevTop) {
      plan.flights.push({ fromSelector: '#discard-pile', toSelector: '.hand-tray', card: prevTop });
    }
  }

  // Opponent flights
  const prevPlayers = new Map((prev.players || []).map((p) => [p.playerId, p]));
  let discarderId = null;
  for (const p of next.players || []) {
    const oldP = prevPlayers.get(p.playerId);
    if (!oldP) continue;
    if (p.playerId !== next.viewerPlayerId && p.cardCount > oldP.cardCount) {
      const targetSel = `[data-player-id="${p.playerId}"]`;
      if (potTaken) {
        plan.flights.push({ fromSelector: '#pots-pile', toSelector: targetSel, isBack: true });
      } else if (deckDrew) {
        plan.flights.push({ fromSelector: '#deck-pile', toSelector: targetSel, isBack: true });
      } else if (discardDrew && prevTop) {
        plan.flights.push({ fromSelector: '#discard-pile', toSelector: targetSel, card: prevTop });
      }
    }
    if (p.cardCount < oldP.cardCount) {
      discarderId = p.playerId;
    }
  }

  // Discard landing animation
  if (nextDiscardCount > prevDiscardCount && nextTop && nextTop.id !== prevTop?.id) {
    plan.newDiscardId = nextTop.id;
    const fromPlayer = discarderId || prev.currentPlayerId;
    const fromSelector = fromPlayer === next.viewerPlayerId ? '.hand-tray' : `[data-player-id="${fromPlayer}"]`;
    plan.flights.push({ fromSelector, toSelector: '#discard-pile', card: nextTop });
  }

  // Melds diff & Burraco celebration
  const prevMelds = collectMeldMaps(prev);
  const nextMelds = collectMeldMaps(next);
  for (const id of nextMelds.cardIds) {
    if (!prevMelds.cardIds.has(id)) {
      plan.newMeldCardIds.add(id);
    }
  }
  for (const [meldId, bType] of nextMelds.meldBurraco.entries()) {
    if (bType && bType !== 'NONE' && prevMelds.meldBurraco.get(meldId) !== bType) {
      plan.celebrateMeldIds.add(meldId);
    }
  }

  pendingAnim = plan;
}

function launchCardFlights(flights, fromRects) {
  if (!flights || flights.length === 0) return;
  if (window.matchMedia?.('(prefers-reduced-motion: reduce)').matches) return;
  const layer = document.getElementById('flight-layer');
  if (!layer) return;

  for (const f of flights) {
    const startRect = fromRects.get(f.fromSelector);
    const toEl = document.querySelector(f.toSelector);
    if (!startRect || !toEl) continue;
    const endRect = toEl.getBoundingClientRect();

    const startX = startRect.left + startRect.width / 2 - 30;
    const startY = startRect.top + startRect.height / 2 - 44;
    const endX = endRect.left + endRect.width / 2 - 30;
    const endY = endRect.top + endRect.height / 2 - 44;

    const wrapper = document.createElement('div');
    wrapper.className = 'flying-card';
    wrapper.innerHTML = f.isBack
      ? '<div class="card-back"><div class="card-back-inner"></div></div>'
      : renderCardHtml(f.card, { pileTop: true });
    wrapper.style.transform = `translate3d(${startX}px, ${startY}px, 0) scale(0.88)`;
    wrapper.style.opacity = '0.96';
    layer.appendChild(wrapper);

    // Force layout before starting CSS transition
    wrapper.getBoundingClientRect();
    requestAnimationFrame(() => {
      wrapper.style.transform = `translate3d(${endX}px, ${endY}px, 0) scale(1)`;
      wrapper.style.opacity = '0.25';
    });

    setTimeout(() => {
      wrapper.remove();
    }, 360);
  }
}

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

function renderAvatarHtml(name, avatarUrl = null, sizeClass = '') {
  if (avatarUrl) {
    return `<img class="avatar-img ${sizeClass}" src="${esc(avatarUrl)}" alt="${esc(name)}" referrerpolicy="no-referrer" />`;
  }
  return `<div class="avatar-sq ${sizeClass} ${avatarColorClass(name)}">${esc(initialsOf(name))}</div>`;
}

function googleIconSvg() {
  return `<svg width="18" height="18" viewBox="0 0 24 24" aria-hidden="true">
    <path fill="#4285F4" d="M23.49 12.27c0-.85-.08-1.68-.22-2.48H12v4.69h6.44a5.5 5.5 0 0 1-2.39 3.61v3h3.87c2.26-2.08 3.57-5.15 3.57-8.82z"/>
    <path fill="#34A853" d="M12 24c3.24 0 5.95-1.07 7.93-2.91l-3.87-3c-1.07.72-2.44 1.15-4.06 1.15-3.13 0-5.78-2.11-6.72-4.96H1.28v3.1A12 12 0 0 0 12 24z"/>
    <path fill="#FBBC05" d="M5.28 14.28a7.2 7.2 0 0 1 0-4.56v-3.1H1.28a12 12 0 0 0 0 10.76l4-3.1z"/>
    <path fill="#EA4335" d="M12 4.75c1.76 0 3.34.61 4.58 1.8l3.44-3.44C17.95 1.19 15.24 0 12 0A12 12 0 0 0 1.28 6.62l4 3.1c.94-2.85 3.59-4.97 6.72-4.97z"/>
  </svg>`;
}

function facebookIconSvg() {
  return `<svg width="18" height="18" viewBox="0 0 24 24" aria-hidden="true">
    <path fill="#FFFFFF" d="M24 12.07C24 5.41 18.63 0 12 0S0 5.4 0 12.07c0 6.02 4.39 11.01 10.13 11.93v-8.44H7.08v-3.49h3.05V9.41c0-3.02 1.79-4.69 4.53-4.69 1.31 0 2.68.24 2.68.24v2.97h-1.51c-1.49 0-1.95.93-1.95 1.89v2.26h3.32l-.53 3.49h-2.79V24C19.61 23.08 24 18.09 24 12.07z"/>
  </svg>`;
}

function fetchServerResources() {
  return fetch('/api/resources')
    .then((res) => (res.ok ? res.json() : null))
    .then((data) => {
      if (data) {
        state.serverResources = data;
        if (state.screen === 'HOME') render();
      }
    })
    .catch(() => {});
}

function renderServerTrafficLight(compact = false, iconOnly = false) {
  const r = state.serverResources;
  const level = r?.level || 'OPTIMAL';
  const statusText = level === 'FULL'
    ? 'Nuovi tavoli bloccati'
    : level === 'HIGH'
      ? 'Pochi tavoli disponibili'
      : 'Nuovi tavoli disponibili';
  const subText = r ? `${r.activeTables}/${r.maxTables} tavoli` : 'Verifica stato...';
  const tooltip = `Semaforo stato server — ${statusText} (${subText}). Verde: ok, Giallo: quasi pieno, Rosso: limite tavoli.`;

  const lightHtml = `
    <span class="traffic-light ${iconOnly ? 'horizontal' : ''}" role="img" aria-label="${esc(tooltip)}">
      <span class="lamp red ${level === 'FULL' ? 'on' : ''}"></span>
      <span class="lamp yellow ${level === 'HIGH' ? 'on' : ''}"></span>
      <span class="lamp green ${level === 'OPTIMAL' ? 'on' : ''}"></span>
    </span>
  `;

  if (iconOnly) {
    return `<div class="traffic-pill" data-tooltip="${esc(tooltip)}" title="${esc(tooltip)}">${lightHtml}</div>`;
  }

  return `
    <div class="traffic-widget ${compact ? 'compact' : ''} ${level}" data-tooltip="${esc(tooltip)}" title="${esc(tooltip)}">
      ${lightHtml}
      <div class="traffic-text">
        <div class="traffic-label">${esc(statusText)}</div>
        <div class="traffic-sub">${esc(subText)}</div>
      </div>
    </div>
  `;
}

function renderCapacityWarningBanner() {
  const r = state.serverResources;
  if (!r || r.level === 'OPTIMAL' || !r.warningMessage) return '';
  const icon = r.level === 'FULL' ? '⛔' : '⚠️';
  return `
    <div class="capacity-banner ${r.level}">
      <span>${icon}</span>
      <span>${esc(r.warningMessage)}</span>
    </div>
  `;
}

function fetchProfile() {
  const guestQuery = state.playerId ? `?guestId=${encodeURIComponent(state.playerId)}` : '';
  return fetch(`/auth/me${guestQuery}`, { credentials: 'same-origin' })
    .then((res) => (res.ok ? res.json() : null))
    .then((data) => {
      if (!data) return;
      state.authenticated = Boolean(data.authenticated);
      state.authProviders = data.providers || { google: false, facebook: false };
      state.recentMatches = Array.isArray(data.recentMatches) ? data.recentMatches : [];
      if (data.profile) {
        state.profileData = data.profile;
        state.elo = data.profile.elo;
        state.provider = data.profile.provider || 'GUEST';
        state.avatarUrl = data.profile.avatarUrl || null;
        if (state.authenticated) {
          state.playerId = data.profile.playerId;
          state.nickname = data.profile.nickname;
          localStorage.setItem('burraco_player_id', data.profile.playerId);
          localStorage.setItem('burraco_nickname', data.profile.nickname);
        }
      }
      render();
    })
    .catch(() => {});
}

function fetchLeaderboard() {
  state.leaderboardLoading = true;
  if (state.screen === 'HOME' && (state.activeSection === 'LEADERBOARD' || state.mobileTab === 'LEADERBOARD')) {
    render();
  }
  return fetch('/api/leaderboard?limit=50')
    .then((res) => (res.ok ? res.json() : []))
    .then((data) => {
      state.leaderboard = Array.isArray(data) ? data : [];
      state.leaderboardLoading = false;
      render();
    })
    .catch(() => {
      state.leaderboardLoading = false;
      render();
    });
}

function formatDateShort(ts) {
  try {
    return new Date(ts).toLocaleDateString('it-IT', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' });
  } catch {
    return '';
  }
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

let activeTooltipEl = null;

function hideTooltip() {
  const box = document.getElementById('tooltip-box');
  if (box) {
    box.classList.remove('visible');
    box.setAttribute('aria-hidden', 'true');
  }
  activeTooltipEl = null;
}

function showTooltipFor(el) {
  const text = el?.getAttribute('data-tooltip');
  const box = document.getElementById('tooltip-box');
  if (!text || !box) return;

  activeTooltipEl = el;
  box.textContent = text;
  box.style.left = '0px';
  box.style.top = '0px';
  box.classList.add('visible');
  box.setAttribute('aria-hidden', 'false');

  const rect = el.getBoundingClientRect();
  const tipRect = box.getBoundingClientRect();
  const margin = 8;

  let left = rect.left + rect.width / 2 - tipRect.width / 2;
  left = Math.max(margin, Math.min(left, window.innerWidth - tipRect.width - margin));

  let top = rect.bottom + 7;
  if (top + tipRect.height + margin > window.innerHeight) {
    top = rect.top - tipRect.height - 7;
  }
  top = Math.max(margin, top);

  box.style.left = `${Math.round(left)}px`;
  box.style.top = `${Math.round(top)}px`;
}

document.addEventListener('pointerover', (e) => {
  if (e.pointerType === 'touch') return;
  const target = e.target.closest('[data-tooltip]');
  if (target) showTooltipFor(target);
});

document.addEventListener('pointerout', (e) => {
  if (!activeTooltipEl) return;
  const nextTarget = e.relatedTarget?.closest?.('[data-tooltip]');
  if (nextTarget !== activeTooltipEl) hideTooltip();
});

document.addEventListener('focusin', (e) => {
  const target = e.target.closest?.('[data-tooltip]');
  if (target) showTooltipFor(target);
});

document.addEventListener('focusout', hideTooltip);
document.addEventListener('pointerdown', hideTooltip);
window.addEventListener('scroll', hideTooltip, true);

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
      if (typeof msg.elo === 'number') state.elo = msg.elo;
      if (msg.provider) state.provider = msg.provider;
      state.avatarUrl = msg.avatarUrl || null;
      state.authenticated = Boolean(msg.provider && msg.provider !== 'GUEST');
      localStorage.setItem('burraco_player_id', msg.playerId);
      localStorage.setItem('burraco_nickname', msg.nickname);
      fetchProfile();
      render();
      break;

    case 'open_tables':
      state.openTables = Array.isArray(msg.tables) ? msg.tables : [];
      if (state.screen === 'HOME') render();
      break;

    case 'server_resources':
      state.serverResources = msg.resources || null;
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
      computeGameAnimations(state.game, msg.state);
      state.game = msg.state;
      state.matchmaking = null;
      state.screen = 'GAME_TABLE';
      const validIds = new Set((msg.state.myHand || []).map((c) => c.id));
      for (const id of Array.from(state.selectedCardIds)) {
        if (!validIds.has(id)) state.selectedCardIds.delete(id);
      }
      if (msg.state.phase === 'MATCH_OVER' || msg.state.phase === 'ROUND_OVER') {
        setTimeout(() => { fetchProfile(); fetchLeaderboard(); }, 400);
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
  const { compact = false, pileTop = false, selected = false, selectable = false, animClass = '', dealIndex = 0 } = opts;
  const isJoker = card.rank === 'JOKER';
  const isRed = card.suit === 'HEARTS' || card.suit === 'DIAMONDS';
  // NOTE: 2s are intentionally rendered as normal cards (no Pinella highlight or badge).
  const cls = [
    'card',
    isJoker ? 'joker' : isRed ? 'red' : 'black',
    compact ? 'compact' : '',
    pileTop ? 'pile-top' : '',
    selected ? 'selected' : '',
    animClass
  ].filter(Boolean).join(' ');

  const styleAttr = animClass === 'card-anim-deal' ? ` style="--deal-i:${dealIndex}"` : '';
  const attrs = (selectable ? `data-action="toggle-card" data-card-id="${card.id}"` : '') + styleAttr;

  if (isJoker) {
    return `
      <div class="${cls}" ${attrs}>
        <div class="card-corner">
          ${compact
            ? '<span class="card-rank" style="font-size:9px;letter-spacing:0">JOLLY</span><span class="card-suit-sm">★</span>'
            : '<span class="card-rank" style="font-size:12px">★</span><span class="card-suit-sm" style="font-size:8px;letter-spacing:0.2px">JOLLY</span>'}
        </div>
        <div class="card-center">
          <span style="font-size:${compact ? '18px' : '26px'}">🃏</span>
          ${!compact ? '<span class="card-joker-label">JOLLY</span>' : ''}
        </div>
        ${!compact ? `
          <div class="card-corner-bottom">
            <span class="card-rank" style="font-size:12px">★</span>
            <span class="card-suit-sm" style="font-size:8px;letter-spacing:0.2px">JOLLY</span>
          </div>
        ` : ''}
      </div>
    `;
  }

  const rSym = RANK_SYMBOL[card.rank] || card.rank;
  const sSym = card.suit ? (SUIT_SYMBOL[card.suit] || '') : '';

  return `
    <div class="${cls}" ${attrs}>
      <div class="card-corner">
        <span class="card-rank">${esc(rSym)}</span>
        <span class="card-suit-sm">${esc(sSym)}</span>
      </div>
      ${!compact ? `<div class="card-center">${esc(sSym)}</div>` : ''}
      ${!compact ? `
        <div class="card-corner-bottom">
          <span class="card-rank">${esc(rSym)}</span>
          <span class="card-suit-sm">${esc(sSym)}</span>
        </div>
      ` : ''}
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
                ${renderAvatarHtml(t.hostName, t.hostAvatarUrl)}
                <div class="table-row-info">
                  <div class="table-row-name">${esc(t.tableName)}</div>
                  <div class="table-row-meta">
                    <span class="mode-badge">${esc(m.short)}</span>
                    <span class="elo-pill" data-tooltip="Valutazione ELO di ${esc(t.hostName)}">${t.hostElo || 1200}</span>
                    <span>${t.targetScore} pt</span>
                    <span class="mode-badge" data-tooltip="${t.showAllDiscards ? 'Tutte le carte negli scarti sono visibili' : 'Negli scarti si vede solo l\'ultima carta'}">${t.showAllDiscards ? 'Scarti: tutti' : 'Scarti: ultima'}</span>
                    <span class="seat-dots" data-tooltip="Posti occupati al tavolo: ${t.seatedCount} su ${t.maxPlayers}">${dots}</span>
                    <span>${t.seatedCount}/${t.maxPlayers}</span>
                  </div>
                </div>
                <button class="btn btn-primary btn-sm" data-action="join-open-table" data-code="${esc(t.roomCode)}" data-tooltip="Entra e siediti a questo tavolo">Siediti</button>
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
  const serverFull = state.serverResources?.level === 'FULL';
  const fullLabel = serverFull
    ? `Limite raggiunto (${state.serverResources.activeTables}/${state.serverResources.maxTables})`
    : null;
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
        <span class="field-label">Punteggio per vincere</span>
        <div class="seg-row">
          ${[1005, 2005].map((pt) => `
            <button class="seg-btn ${state.selectedTargetScore === pt ? 'selected' : ''}" data-action="select-score" data-score="${pt}">${pt} pt</button>
          `).join('')}
        </div>
      </div>

      <div>
        <span class="field-label">Monte scarti</span>
        <div class="seg-row">
          <button class="seg-btn ${!state.showAllDiscards ? 'selected' : ''}" data-action="set-show-discards" data-show="false">Solo ultima</button>
          <button class="seg-btn ${state.showAllDiscards ? 'selected' : ''}" data-action="set-show-discards" data-show="true">Vedi tutti</button>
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

      <button class="btn btn-primary btn-full" data-action="create-room" ${serverFull ? 'disabled' : ''}>
        ${serverFull ? esc(fullLabel) : `Crea Tavolo (${esc(mode.short)})`}
      </button>

      <button class="btn btn-secondary btn-full" data-action="quick-match">
        Partita Veloce (${esc(mode.short)})
      </button>

      <button class="btn btn-outline btn-full" data-action="play-bots" ${serverFull ? 'disabled' : ''}>
        ${serverFull ? 'Tavoli pieni (riprova tra poco)' : `Gioca Subito vs Bot (${esc(mode.short)})`}
      </button>

      <hr class="divider" />

      <div class="join-row">
        <input id="join-code-input" class="input" type="text" maxlength="6" value="${esc(state.joinCode)}" placeholder="CODICE" />
        <button class="btn btn-secondary" data-action="join-room">Entra</button>
      </div>

      ${renderServerTrafficLight(false)}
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

function renderLeaderboardPanel() {
  return `
    <div class="panel" style="max-width:860px;margin:0 auto">
      <div class="panel-header">
        <h2 class="panel-title">Classifica ELO <span class="count-pill ${state.leaderboard.length ? '' : 'muted'}">${state.leaderboard.length}</span></h2>
        <button class="btn btn-outline btn-sm" data-action="refresh-leaderboard">Aggiorna</button>
      </div>
      ${state.leaderboardLoading ? '<div class="empty-lobby"><div class="empty-lobby-title">Caricamento classifica...</div></div>' : ''}
      ${!state.leaderboardLoading && state.leaderboard.length === 0 ? `
        <div class="empty-lobby">
          <div class="empty-lobby-title">Nessun giocatore in classifica ancora</div>
          <div class="empty-lobby-sub">Gioca una partita completa o accedi con Google/Facebook per apparire qui!</div>
        </div>
      ` : ''}
      ${!state.leaderboardLoading && state.leaderboard.length > 0 ? `
        <div class="lb-list">
          ${state.leaderboard.map((entry) => {
            const medal = entry.rank === 1 ? '🥇' : entry.rank === 2 ? '🥈' : entry.rank === 3 ? '🥉' : `#${entry.rank}`;
            const isMe = entry.playerId === state.playerId;
            return `
              <div class="lb-row ${isMe ? 'me' : ''}">
                <div class="lb-rank">${medal}</div>
                ${renderAvatarHtml(entry.nickname, entry.avatarUrl, 'sm')}
                <div class="lb-info">
                  <div class="lb-name">
                    <span>${esc(entry.nickname)}${isMe ? ' (Tu)' : ''}</span>
                    ${entry.provider !== 'GUEST' ? `<span class="provider-badge ${entry.provider}">${entry.provider === 'GOOGLE' ? 'G' : entry.provider === 'FACEBOOK' ? 'FB' : '★'}</span>` : ''}
                  </div>
                  <div class="lb-sub">${entry.wins}V / ${entry.gamesPlayed}G (${entry.winRatePercent}%) • ${entry.totalBurracos} Burraco</div>
                </div>
                <div class="lb-elo">${entry.elo}</div>
              </div>
            `;
          }).join('')}
        </div>
      ` : ''}
    </div>
  `;
}

function renderProfilePanel() {
  const p = state.profileData || {
    playerId: state.playerId,
    nickname: state.nickname,
    provider: state.provider,
    email: null,
    avatarUrl: state.avatarUrl,
    elo: state.elo,
    peakElo: state.elo,
    gamesPlayed: 0,
    wins: 0,
    losses: 0,
    cleanBurracos: 0,
    semiCleanBurracos: 0,
    dirtyBurracos: 0,
    totalPointsScored: 0,
    currentWinStreak: 0,
    bestWinStreak: 0
  };
  const winRate = p.gamesPlayed > 0 ? Math.round((p.wins * 100) / p.gamesPlayed) : 0;
  const provLabel = p.provider === 'GOOGLE' ? 'Google' : p.provider === 'FACEBOOK' ? 'Facebook' : p.provider === 'EMAIL' ? 'Account' : 'Ospite';
  const authGuestParam = state.playerId ? `?guestId=${encodeURIComponent(state.playerId)}` : '';
  const nickDefault = state.authNickname || state.nickname;

  return `
    <div style="max-width:860px;margin:0 auto;display:flex;flex-direction:column;gap:14px">
      <div class="panel profile-header-card">
        ${renderAvatarHtml(p.nickname, p.avatarUrl, 'lg')}
        <div class="profile-header-meta">
          <div class="profile-name-row">
            <span class="profile-name">${esc(p.nickname)}</span>
            <span class="provider-badge ${p.provider}">${provLabel}</span>
          </div>
          ${p.email ? `<div class="profile-email">${esc(p.email)}</div>` : '<div class="profile-email">Collega Google o Facebook per salvare ELO e statistiche su tutti i dispositivi.</div>'}
        </div>
        ${state.authenticated ? '<button class="btn btn-outline btn-sm" data-action="logout">Esci</button>' : ''}
      </div>

      ${!state.authenticated ? `
        <div class="panel">
          <div class="panel-header" style="margin-bottom:10px">
            <h3 class="panel-title" style="font-size:16px">Accedi o Registrati</h3>
          </div>

          <div class="seg-row" style="margin-bottom:12px">
            <button type="button" class="seg-btn ${state.authTab === 'LOGIN' ? 'selected' : ''}" data-action="set-auth-tab" data-tab="LOGIN">Accedi</button>
            <button type="button" class="seg-btn ${state.authTab === 'REGISTER' ? 'selected' : ''}" data-action="set-auth-tab" data-tab="REGISTER">Registrati</button>
          </div>

          <form class="auth-form" id="email-auth-form">
            ${state.authTab === 'REGISTER' ? `
              <div>
                <label class="field-label" for="auth-nickname-input">Nickname</label>
                <input id="auth-nickname-input" class="input" type="text" maxlength="18" value="${esc(nickDefault)}" placeholder="Il tuo nome giocatore" required />
              </div>
            ` : ''}
            <div>
              <label class="field-label" for="auth-email-input">Email</label>
              <input id="auth-email-input" class="input" type="email" autocomplete="email" value="${esc(state.authEmail)}" placeholder="nome@esempio.it" required />
            </div>
            <div>
              <label class="field-label" for="auth-password-input">Password</label>
              <input id="auth-password-input" class="input" type="password" autocomplete="${state.authTab === 'REGISTER' ? 'new-password' : 'current-password'}" minlength="6" value="${esc(state.authPassword)}" placeholder="${state.authTab === 'REGISTER' ? 'Almeno 6 caratteri' : 'La tua password'}" required />
            </div>
            <button type="submit" class="btn btn-primary btn-full" ${state.authBusy ? 'disabled' : ''}>
              ${state.authBusy ? 'Attendere...' : (state.authTab === 'REGISTER' ? 'Crea Account' : 'Accedi')}
            </button>
          </form>

          <div class="auth-divider">oppure</div>

          <div class="oauth-stack">
            <button class="btn btn-oauth-google btn-full" data-action="login-oauth" data-provider="google" data-url="/auth/google${authGuestParam}">
              ${googleIconSvg()} <span>Continua con Google</span>
            </button>
            <button class="btn btn-oauth-facebook btn-full" data-action="login-oauth" data-provider="facebook" data-url="/auth/facebook${authGuestParam}">
              ${facebookIconSvg()} <span>Continua con Facebook</span>
            </button>
          </div>
          ${(!state.authProviders.google || !state.authProviders.facebook) ? `
            <p class="oauth-hint" style="margin-top:8px">
              Email + Password già attivo • OAuth: Google ${state.authProviders.google ? 'attivo' : 'da configurare'} • Facebook ${state.authProviders.facebook ? 'attivo' : 'da configurare'}.
            </p>
          ` : ''}
        </div>
      ` : ''}

      <div class="panel">
        <div class="panel-header" style="margin-bottom:10px">
          <h3 class="panel-title" style="font-size:16px">Valutazione & Statistiche</h3>
          <button class="btn btn-outline btn-sm" data-action="refresh-profile">Aggiorna</button>
        </div>
        <div class="elo-hero-grid" style="margin-bottom:10px">
          <div class="stat-tile">
            <div class="stat-val green">${p.elo}</div>
            <div class="stat-lbl">ELO Attuale</div>
          </div>
          <div class="stat-tile">
            <div class="stat-val gold">${p.peakElo}</div>
            <div class="stat-lbl">Picco ELO</div>
          </div>
          <div class="stat-tile">
            <div class="stat-val">${p.currentWinStreak}</div>
            <div class="stat-lbl">Serie (max ${p.bestWinStreak})</div>
          </div>
        </div>
        <div class="stats-grid">
          <div class="stat-tile">
            <div class="stat-val">${p.gamesPlayed}</div>
            <div class="stat-lbl">Partite</div>
          </div>
          <div class="stat-tile">
            <div class="stat-val green">${p.wins} (${winRate}%)</div>
            <div class="stat-lbl">Vittorie</div>
          </div>
          <div class="stat-tile">
            <div class="stat-val gold">${p.cleanBurracos}</div>
            <div class="stat-lbl">Burraco Puliti</div>
          </div>
          <div class="stat-tile">
            <div class="stat-val">${p.semiCleanBurracos} / ${p.dirtyBurracos}</div>
            <div class="stat-lbl">Semi / Sporchi</div>
          </div>
        </div>
      </div>

      <div class="panel">
        <div class="panel-header" style="margin-bottom:10px">
          <h3 class="panel-title" style="font-size:16px">Ultime Partite</h3>
        </div>
        ${state.recentMatches.length === 0 ? `
          <div class="empty-lobby">
            <div class="empty-lobby-title">Nessuna partita conclusa</div>
            <div class="empty-lobby-sub">Completa una partita online per vedere lo storico e le variazioni ELO.</div>
          </div>
        ` : `
          <div class="history-list">
            ${state.recentMatches.map((m) => {
              const mode = modeInfo(m.mode);
              return `
                <div class="history-row">
                  <div class="history-res ${m.won ? 'win' : 'loss'}">${m.won ? 'V' : 'S'}</div>
                  <div class="history-meta">
                    <div class="history-title">${esc(mode.short)} vs ${esc(m.opponentSummary)}</div>
                    <div class="history-sub">${m.score} pt • ${esc(formatDateShort(m.timestampMs))}</div>
                  </div>
                  <div class="history-delta ${m.eloDelta >= 0 ? 'pos' : 'neg'}">${m.eloDelta >= 0 ? '+' : ''}${m.eloDelta}</div>
                </div>
              `;
            }).join('')}
          </div>
        `}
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
      <header class="win-titlebar">
        <div class="brand-left">
          <img class="brand-icon" src="/icons/icon-192.png" alt="Burraco" />
          <div>
            <div class="brand-wordmark">Burraco Online</div>
            <div class="brand-sub" data-tooltip="Stato connessione al server di gioco">Circolo Italiano • FIBUR 18+11 • <span class="conn-dot ${state.connectionStatus}"></span> ${statusLabel}</div>
          </div>
        </div>
        <div class="brand-actions">
          ${renderServerTrafficLight(true, true)}
          <button class="btn btn-secondary btn-sm" data-action="toggle-fullscreen" data-tooltip="${state.isFullscreen ? 'Esci dalla modalità schermo intero' : 'Attiva la modalità schermo intero'}" aria-label="Schermo intero">${state.isFullscreen ? '⤡ Esci' : '⛶ Full'}</button>
          ${state.installPrompt ? '<button class="btn btn-primary btn-sm" data-action="install-pwa" data-tooltip="Installa Burraco Online sul dispositivo">Installa</button>' : ''}
        </div>
      </header>

      <nav class="win-menubar">
        <button class="menu-btn ${state.activeSection === 'HOME' && state.mobileTab === 'TABLES' ? 'active' : ''}" data-action="set-tab" data-tab="TABLES" data-tooltip="Elenco tavoli pubblici in attesa di ospiti">
          <span>Tavoli (${state.openTables.length})</span>
        </button>
        <button class="menu-btn ${state.activeSection === 'HOME' && state.mobileTab === 'PLAY' ? 'active' : ''}" data-action="set-tab" data-tab="PLAY" data-tooltip="Crea un nuovo tavolo o unisciti con codice">
          <span>Crea / Gioca</span>
        </button>
        <button class="menu-btn ${state.activeSection === 'LEADERBOARD' ? 'active' : ''}" data-action="set-tab" data-tab="LEADERBOARD" data-tooltip="Classifica generale dei giocatori per ELO">
          <span>Classifica</span>
        </button>
        <button class="menu-btn ${state.activeSection === 'PROFILE' ? 'active' : ''}" data-action="set-tab" data-tab="PROFILE" data-tooltip="Profilo, statistiche, storico partite e login">
          <span>Profilo</span>
        </button>
        <button class="menu-btn menu-shortcut" data-action="quick-match" data-tooltip="Trova subito altri giocatori online">
          <span>Partita Veloce</span>
        </button>
        <button class="menu-btn menu-shortcut" data-action="play-bots" data-tooltip="Avvia subito un tavolo contro i Bot">
          <span>Vs Bot</span>
        </button>
        <div class="menu-spacer"></div>
        <div class="menu-user" data-action="set-tab" data-tab="PROFILE" data-tooltip="Apri il tuo profilo e il tuo punteggio ELO">
          ${renderAvatarHtml(state.nickname, state.avatarUrl, 'sm')}
          <span class="menu-user-name">${esc(state.nickname)}</span>
          <span class="elo-pill">${state.elo}</span>
        </div>
      </nav>

      <main class="stage">
        ${renderCapacityWarningBanner()}
        ${state.activeSection === 'LEADERBOARD' ? renderLeaderboardPanel() : state.activeSection === 'PROFILE' ? renderProfilePanel() : `
          ${renderInviteCard()}
          <div class="hub-grid">
            <div class="hub-col ${state.mobileTab === 'TABLES' ? '' : 'mobile-hidden'}">
              ${renderOpenTablesPanel()}
            </div>
            <div class="hub-col ${state.mobileTab === 'PLAY' ? '' : 'mobile-hidden'}">
              ${renderCreateTablePanel()}
            </div>
          </div>
        `}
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
            <button class="btn-icon" data-action="leave" data-tooltip="Esci dal tavolo e torna alla schermata principale" aria-label="Esci">←</button>
            <div>
              <h2 class="lobby-title">${esc(displayName)}</h2>
              <p class="lobby-sub">${esc(m.title)} • Punteggio per vincere: ${room.targetScore} pt • Scarti: ${room.showAllDiscards ? 'Vedi tutti' : 'Solo ultima'}</p>
            </div>
            <button class="btn-icon push-right ${state.isFullscreen ? 'active' : ''}" data-action="toggle-fullscreen" data-tooltip="${state.isFullscreen ? 'Esci da schermo intero' : 'Attiva schermo intero'}" aria-label="Schermo intero">${state.isFullscreen ? '⤡' : '⛶'}</button>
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
                <button class="btn btn-primary btn-sm" data-action="share-link" data-tooltip="Invia il link del tavolo con WhatsApp o menu di condivisione">Condividi Link</button>
                <button class="btn btn-secondary btn-sm" data-action="copy-link" data-tooltip="Copia negli appunti il link diretto del tavolo">Copia Link</button>
                <button class="btn btn-outline btn-sm" data-action="copy-code" data-tooltip="Copia negli appunti il codice a 6 caratteri">Copia Codice</button>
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
                    ${occupied ? renderAvatarHtml(seat.name, seat.avatarUrl, 'sm') : '<div class="avatar-sq sm" style="background:var(--bg-panel);color:var(--text-muted);border:1px dashed var(--border)">+</div>'}
                    <div class="seat-meta">
                      <div class="seat-team">${esc(seat.teamLabel)}</div>
                      <div class="seat-name ${occupied ? '' : 'empty'}">
                        ${occupied ? `${esc(seat.name)}${isMe ? ' (Tu)' : ''} <span class="elo-pill">${seat.elo || 1200}</span>` : 'In attesa di un ospite...'}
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
        <div class="melds-strip-scroll">
          <div class="melds-strip">
            ${team.melds.map((meld) => {
              const b = BURRACO_META[meld.burracoType];
              const bTip = meld.burracoType === 'CLEAN'
                ? 'Burraco Pulito (+200 pt): almeno 7 carte senza matta'
                : meld.burracoType === 'SEMI_CLEAN'
                  ? 'Burraco Semipulito (+150 pt): almeno 7 carte naturali + 1 matta'
                  : 'Burraco Sporco (+100 pt): almeno 7 carte con 1 matta';
              const celebrate = pendingAnim.celebrateMeldIds.has(meld.id);
              const attrs = canAttach ? `data-action="attach-meld" data-meld-id="${esc(meld.id)}" data-tooltip="Clicca per attaccare le carte selezionate a questo gioco"` : '';
              return `
                <div class="meld-box ${canAttach ? 'attachable' : ''} ${celebrate ? 'burraco-just-formed' : ''}" ${attrs}>
                  <div class="meld-meta">
                    ${b ? `<span class="burraco-badge ${meld.burracoType}" data-tooltip="${esc(bTip)}">${b.label} +${b.bonus}</span>` : ''}
                    ${canAttach ? '<span class="attach-hint">+ Attacca</span>' : ''}
                  </div>
                  <div class="meld-cards">
                    ${meld.cards.map((c) => renderCardHtml(c, {
                      compact: true,
                      animClass: pendingAnim.newMeldCardIds.has(c.id) ? 'card-anim-meld' : ''
                    })).join('')}
                  </div>
                </div>
              `;
            }).join('')}
          </div>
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
        <button class="btn-icon ${state.isFullscreen ? 'active' : ''}" data-action="toggle-fullscreen" data-tooltip="${state.isFullscreen ? 'Esci dalla modalità schermo intero' : 'Attiva la modalità schermo intero'}" aria-label="Schermo intero">${state.isFullscreen ? '⤡' : '⛶'}</button>
        <button class="btn-icon" data-action="toggle-chat" data-tooltip="Apri chat rapida con frasi predefinite" aria-label="Chat rapida">💬</button>
        <button class="btn-icon" data-action="leave" data-tooltip="Abbandona la partita e torna ai tavoli" aria-label="Esci">⎋</button>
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
            <div class="player-strip ${isCurrent ? 'active' : ''}" data-player-id="${esc(p.playerId)}">
              ${renderAvatarHtml(p.name, p.avatarUrl, 'sm')}
              <div class="opp-meta">
                <div class="opp-role ${isPartner ? 'partner' : ''}">${role}</div>
                <div class="opp-name">${esc(p.name)} <span class="elo-pill" data-tooltip="Valutazione ELO di ${esc(p.name)}">${p.elo || 1200}</span></div>
              </div>
              <span class="opp-count" data-tooltip="Carte in mano a ${esc(p.name)}">${p.cardCount}</span>
              ${(showClock && isCurrent) ? `<span class="clock-box ${oppClockClass}" data-tooltip="Tempo rimanente per il turno di ${esc(p.name)}">${formatClock(g.turnSecondsRemaining)}</span>` : ''}
            </div>
          `;
        }).join('')}
      </div>

      <div class="table-center">
        <div class="board-zone opp-board">
          ${otherTeams.map((t) => renderMeldSection(`Piano avversari (${t.name})${t.tookPot ? ' • Pozzetto preso' : ''}`, t, false)).join('')}
        </div>

        <div class="table-center-strip">
          <div class="pile-slot">
            <span class="pile-label">Mazzo</span>
            <div id="deck-pile" class="card-back ${canDraw ? 'clickable' : ''}" data-tooltip="${canDraw ? `Clicca per pescare 1 carta dal mazzo (${g.drawPileCount} rimaste)` : `Mazzo: ${g.drawPileCount} carte rimaste`}" ${canDraw ? 'data-action="draw-deck"' : ''}>
              <div class="card-back-inner">
                <span class="card-back-count">${g.drawPileCount}</span>
              </div>
            </div>
          </div>

          <div class="pile-slot discard-slot">
            <div class="discard-header">
              <span class="pile-label">Scarti (${typeof g.discardPileCount === 'number' ? g.discardPileCount : g.discardPile.length}) • ${g.showAllDiscards ? 'Tutti visibili' : 'Solo ultima'}</span>
            </div>
            ${!topDiscard ? '<div id="discard-pile" class="empty-discard" data-tooltip="Monte scarti vuoto">Vuoto</div>' : (
              g.showAllDiscards
                ? `<div id="discard-pile" class="discard-fan ${canDraw ? 'clickable' : ''}" data-tooltip="${canDraw ? 'Clicca per raccogliere tutte le carte dagli scarti' : 'Carte attualmente negli scarti'}" ${canDraw ? 'data-action="draw-discard"' : ''}>
                    ${g.discardPile.map((c, idx) => renderCardHtml(c, {
                      pileTop: true,
                      animClass: (idx === g.discardPile.length - 1 && pendingAnim.newDiscardId === c.id) ? 'card-anim-discard' : ''
                    })).join('')}
                  </div>`
                : `<div id="discard-pile" class="discard-wrap ${canDraw ? 'clickable' : ''}" data-tooltip="${canDraw ? 'Clicca per raccogliere tutte le carte dagli scarti' : 'Ultima carta scartata (le precedenti sono coperte)'}" ${canDraw ? 'data-action="draw-discard"' : ''}>
                    ${renderCardHtml(topDiscard, {
                      pileTop: true,
                      animClass: pendingAnim.newDiscardId === topDiscard.id ? 'card-anim-discard' : ''
                    })}
                    <span class="discard-count-badge ${canDraw ? 'active' : ''}">${typeof g.discardPileCount === 'number' ? g.discardPileCount : g.discardPile.length}</span>
                  </div>`
            )}
          </div>

          <div class="pile-slot pots-area">
            <span class="pile-label">Pozzetti</span>
            ${g.remainingPotSizes.length === 0
              ? '<span id="pots-pile" class="pile-label" style="opacity:0.7">Tutti presi</span>'
              : `<div id="pots-pile" class="pots-chips">${g.remainingPotSizes.map((sz) => `<div class="pot-mini-card ${sz === 18 ? 'solo-18' : ''}" data-tooltip="${sz === 18 ? 'Pozzetto da 18 carte: va al primo giocatore che esaurisce la mano (3 giocatori FIBUR)' : 'Pozzetto da 11 carte: si prende svuotando la mano'}">${sz}</div>`).join('')}</div>`}
            ${soloPlayer ? `<span class="solo-tag">Solo: ${esc(soloPlayer.name)}</span>` : ''}
          </div>
        </div>

        <div class="board-zone my-board">
          ${myTeam ? renderMeldSection(`Il tuo piano (${myTeam.name})${myTeam.tookPot ? ' • Pozzetto preso' : ''}`, myTeam, canAttach) : ''}
        </div>
      </div>

      <div class="status-bar">
        <div class="hint-banner ${isMyTurn ? 'my-turn' : ''}">${esc(hint)}</div>
        ${(showClock && isMyTurn) ? `<span class="clock-box ${myClockClass}" data-tooltip="Tempo rimanente per completare il tuo turno">${formatClock(g.turnSecondsRemaining)}</span>` : ''}
      </div>

      <div class="action-bar">
        <button class="btn btn-primary btn-grow" data-action="play-meld" data-tooltip="Cala sul tuo piano le carte selezionate (minimo 3)" ${canPlayMeld ? '' : 'disabled'}>Cala</button>
        <button class="btn btn-danger btn-grow" data-action="discard" data-tooltip="Scarta la carta selezionata e passa il turno" ${canDiscard ? '' : 'disabled'}>Scarta</button>
        ${selCount > 0 ? '<button class="btn btn-outline btn-tool" data-action="clear-sel" data-tooltip="Deseleziona tutte le carte in mano" aria-label="Deseleziona">✕</button>' : ''}
        <button class="btn btn-secondary btn-tool" data-action="toggle-sort" data-tooltip="Cambia ordinamento delle carte in mano (per seme o per valore)">Ord: ${state.sortMode === 'SUIT' ? 'Seme' : 'Valore'}</button>
      </div>

      <div class="hand-tray">
        <div class="hand-cards">
          ${sortedHand.map((c, idx) => renderCardHtml(c, {
            selected: state.selectedCardIds.has(c.id),
            selectable: true,
            animClass: pendingAnim.isDeal ? 'card-anim-deal' : (pendingAnim.enteredHandIds.has(c.id) ? 'card-anim-draw' : ''),
            dealIndex: idx
          })).join('')}
        </div>
      </div>

      ${(g.lastRoundSummary && (g.phase === 'ROUND_OVER' || g.phase === 'MATCH_OVER'))
        ? renderSummaryModal(g.lastRoundSummary)
        : ''}
    </div>
  `;
}

function render() {
  hideTooltip();
  const root = document.getElementById('app');
  if (!root) return;

  const handTray = root.querySelector('.hand-tray');
  const tableCenter = root.querySelector('.table-center');
  const stageEl = root.querySelector('.stage');
  const handScrollLeft = handTray ? handTray.scrollLeft : 0;
  const tableScrollTop = tableCenter ? tableCenter.scrollTop : 0;
  const stageScrollTop = stageEl ? stageEl.scrollTop : 0;

  // Capture source bounding rects before re-render for flying card animations
  const flightsToRun = pendingAnim.flights.slice();
  const fromRects = new Map();
  if (flightsToRun.length > 0 && state.screen === 'GAME_TABLE') {
    for (const f of flightsToRun) {
      const el = document.querySelector(f.fromSelector);
      if (el) fromRects.set(f.fromSelector, el.getBoundingClientRect());
    }
  }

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

  if (flightsToRun.length > 0 && state.screen === 'GAME_TABLE') {
    launchCardFlights(flightsToRun, fromRects);
  }
  resetPendingAnim();
}

document.addEventListener('input', (e) => {
  if (e.target.id === 'nickname-input' || e.target.id === 'invite-nickname-input') {
    state.nickname = e.target.value.slice(0, 18);
    localStorage.setItem('burraco_nickname', state.nickname);
  } else if (e.target.id === 'auth-email-input') {
    state.authEmail = e.target.value;
  } else if (e.target.id === 'auth-password-input') {
    state.authPassword = e.target.value;
  } else if (e.target.id === 'auth-nickname-input') {
    state.authNickname = e.target.value.slice(0, 18);
  } else if (e.target.id === 'table-name-input') {
    state.tableNameInput = e.target.value.slice(0, 28);
  } else if (e.target.id === 'join-code-input') {
    state.joinCode = e.target.value.toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 6);
    e.target.value = state.joinCode;
  }
});

document.addEventListener('submit', async (e) => {
  if (e.target.id !== 'email-auth-form') return;
  e.preventDefault();
  if (state.authBusy) return;

  const isRegister = state.authTab === 'REGISTER';
  const endpoint = isRegister ? '/auth/register' : '/auth/login';
  const body = isRegister
    ? {
        email: state.authEmail.trim(),
        password: state.authPassword,
        nickname: (state.authNickname || state.nickname || '').trim(),
        guestPlayerId: state.playerId
      }
    : {
        email: state.authEmail.trim(),
        password: state.authPassword
      };

  state.authBusy = true;
  render();
  try {
    const res = await fetch(endpoint, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      credentials: 'same-origin',
      body: JSON.stringify(body)
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
      showToast(data.error || 'Errore di autenticazione');
      state.authBusy = false;
      render();
      return;
    }

    state.authBusy = false;
    state.authPassword = '';
    state.authenticated = true;
    state.recentMatches = Array.isArray(data.recentMatches) ? data.recentMatches : [];
    if (data.profile) {
      state.profileData = data.profile;
      state.playerId = data.profile.playerId;
      state.nickname = data.profile.nickname;
      state.elo = data.profile.elo;
      state.provider = data.profile.provider || 'EMAIL';
      state.avatarUrl = data.profile.avatarUrl || null;
      localStorage.setItem('burraco_player_id', data.profile.playerId);
      localStorage.setItem('burraco_nickname', data.profile.nickname);
    }
    showToast(isRegister ? `Account creato! Benvenuto, ${state.nickname}!` : `Bentornato, ${state.nickname}!`);
    if (ws) {
      ws.close();
    } else {
      ensureConnected();
    }
    fetchLeaderboard();
    render();
  } catch {
    state.authBusy = false;
    showToast('Errore di rete durante l\'accesso');
    render();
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

    case 'set-tab': {
      const tab = el.dataset.tab;
      state.mobileTab = tab;
      if (tab === 'LEADERBOARD') {
        state.activeSection = 'LEADERBOARD';
        fetchLeaderboard();
      } else if (tab === 'PROFILE') {
        state.activeSection = 'PROFILE';
        fetchProfile();
      } else {
        state.activeSection = 'HOME';
      }
      render();
      break;
    }

    case 'refresh-leaderboard':
      fetchLeaderboard();
      break;

    case 'refresh-profile':
      fetchProfile();
      break;

    case 'set-auth-tab':
      state.authTab = el.dataset.tab === 'REGISTER' ? 'REGISTER' : 'LOGIN';
      render();
      break;

    case 'login-oauth': {
      const provider = el.dataset.provider;
      const enabled = provider === 'google' ? state.authProviders.google : state.authProviders.facebook;
      if (!enabled) {
        showToast(`Login ${provider === 'google' ? 'Google' : 'Facebook'} non ancora configurato su questo server`);
        return;
      }
      window.location.href = el.dataset.url;
      break;
    }

    case 'logout':
      fetch('/auth/logout', { method: 'POST', credentials: 'same-origin' })
        .finally(() => {
          state.authenticated = false;
          state.provider = 'GUEST';
          state.avatarUrl = null;
          state.profileData = null;
          state.recentMatches = [];
          const freshId = crypto.randomUUID ? crypto.randomUUID() : `guest_${Date.now()}`;
          state.playerId = freshId;
          localStorage.setItem('burraco_player_id', freshId);
          showToast('Disconnesso dall\'account');
          if (ws) {
            ws.close();
          }
          render();
        });
      break;

    case 'filter-tables':
      state.lobbyFilterMode = el.dataset.filter;
      render();
      break;

    case 'refresh-tables':
      fetchServerResources();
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

    case 'set-show-discards':
      state.showAllDiscards = el.dataset.show === 'true';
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
        sendRaw({ type: 'join_matchmaking', mode: state.selectedMode, targetScore: state.selectedTargetScore, showAllDiscards: state.showAllDiscards });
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
          tableName: state.tableNameInput.trim(),
          showAllDiscards: state.showAllDiscards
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
          tableName: 'Partita vs Bot',
          showAllDiscards: state.showAllDiscards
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
if (initialAuthError) {
  showToast(initialAuthError);
  window.history.replaceState({}, '', window.location.pathname);
} else if (initialAuthOk) {
  state.activeSection = 'PROFILE';
  state.mobileTab = 'PROFILE';
  showToast(`Accesso effettuato con ${initialAuthOk === 'google' ? 'Google' : 'Facebook'}!`);
  window.history.replaceState({}, '', window.location.pathname);
}
if (initialJoin) {
  loadInvitePreview(initialJoin);
}
fetchProfile();
fetchLeaderboard();
fetchServerResources();
ensureConnected();
