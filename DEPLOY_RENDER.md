# Burraco Online — Guida PWA e Deploy su Render (Piano Free)

Il progetto è una **PWA (Progressive Web App)** con backend autoritativo in Kotlin/Ktor (WebSockets) e motore di gioco condiviso per **1 vs 1**, **2 vs 2** e **3 Giocatori (regola ufficiale FIBUR 18+11)**.

## Struttura del progetto
- `:shared` — Motore delle regole del Burraco, validatore combinazioni/Burraco, bot e protocollo JSON WebSocket.
- `:server` — Server Ktor Netty con endpoint `/ws`, `/health`, `/api/info` e **PWA statica** servita su `/` (`server/src/main/resources/static/`).

## 1. Avvio in locale
```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat :server:run
```
Poi apri nel browser `http://localhost:8080`.

## 2. Pubblicazione su GitHub
```powershell
git add .
git commit -m "Solo PWA + server Ktor pronto per Render"
git push
```

## 3. Deploy su Render (Piano Free)
1. Accedi a [render.com](https://render.com) (nessuna carta di credito richiesta sul piano Free).
2. Crea il servizio con **New + → Blueprint** (oppure **Web Service** con runtime **Docker**) collegando il repository `BurracoOnline`.
3. Render userà automaticamente il `./Dockerfile` nella root e `render.yaml` (regione `frankfurt`, piano `free`, health check `/health`).
4. Al termine del build, ogni successivo `git push` aggiornerà automaticamente server e PWA.

## 4. Verifica
Apri nel browser:
- `https://<tuo-servizio>.onrender.com/` → apre direttamente la **PWA Burraco Online**.
- `https://<tuo-servizio>.onrender.com/api/info` → info del servizio e path `/ws` e `/health`.
- `https://<tuo-servizio>.onrender.com/health` → risponde `{"status":"ok","rooms":0,"players":0}`.

## 5. Installazione della PWA e inviti
- **iPhone / iPad (Safari):** tocca **Condividi → Aggiungi alla schermata Home**.
- **Android (Chrome):** tocca il pulsante **Installa** nella Home dell'app o il menu del browser **Installa app**.
- **PC / Mac:** usa l'icona di installazione nella barra indirizzi del browser.
- **Link d'invito:** dentro una stanza privata premi **Invita** per copiare un link diretto `https://<tuo-servizio>.onrender.com/?join=CODICE` da inviare su WhatsApp.

## 6. Login Email/Password, Google, Facebook e Database persistente
La PWA include subito sia **Ospite** sia la registrazione/accesso classico **Email + Password** (password salvate con hash sicuro `PBKDF2-SHA256`, nessuna chiave esterna richiesta).

Per rendere profili/classifica persistenti ai riavvii su Render e attivare anche **Google / Facebook**, aggiungi queste variabili ambiente nella scheda **Environment** del servizio Render:

- `PUBLIC_BASE_URL` = `https://<tuo-servizio>.onrender.com`
- `SESSION_SECRET` = una stringa casuale lunga (es. 32+ caratteri) per firmare i cookie di sessione
- `MAX_TABLES` = *(opzionale)* limite massimo di tavoli contemporanei (se omesso, viene calcolato automaticamente da RAM e CPU disponibili — es. ~26 tavoli su Render Free 512 MB; la PWA mostra barra risorse e avviso quando il server è quasi pieno o al limite)
- `DATABASE_URL` = URL PostgreSQL (es. **Render Postgres**, **Neon** o **Supabase** free tier) — le tabelle `players` e `match_history` vengono create automaticamente all'avvio
- **Login Google** (Google Cloud Console → Credentials → OAuth 2.0 Client ID):
  - `GOOGLE_CLIENT_ID`
  - `GOOGLE_CLIENT_SECRET`
  - Redirect URI autorizzato: `https://<tuo-servizio>.onrender.com/auth/google/callback`
- **Login Facebook** (Meta for Developers → Facebook Login):
  - `FACEBOOK_APP_ID`
  - `FACEBOOK_APP_SECRET`
  - Valid OAuth Redirect URI: `https://<tuo-servizio>.onrender.com/auth/facebook/callback`

*(Quando un giocatore ospite effettua il login con Google o Facebook, il server collega automaticamente le sue partite ed ELO già accumulati al nuovo account.)*

## 7. Note sul piano Free di Render
- **Sleep per inattività:** dopo **15 minuti** senza connessioni/messaggi attivi, il container si mette in pausa.
- **Cold start:** il primo giocatore che apre la PWA dopo lo sleep attende circa **~50 secondi** per il risveglio.
- **Partite in corso:** i ping WebSocket attivi mantengono sveglio il server finché ci sono giocatori connessi.
- **Upgrade opzionale:** per eliminare lo sleep e il cold start basta passare al piano **Starter** (\$7/mese).
