# Deploy del server su Render (Piano Free)

Il repository è già pronto per il deploy con Docker Blueprint su **Render** (regione **Frankfurt**, piano **Free**, nessuna carta di credito richiesta).

## 1. Carica il progetto su GitHub
Crea un repository su GitHub e fai push del progetto dalla root:

```bash
git init
git add .
git commit -m "Burraco Online MVP con config Render"
git branch -M main
git remote add origin https://github.com/<TUO-UTENTE>/BurracoOnLine.git
git push -u origin main
```

## 2. Crea il servizio su Render tramite Blueprint
1. Accedi a [render.com](https://render.com) (puoi entrare con GitHub, senza inserire carta).
2. Clicca **New + → Blueprint**.
3. Seleziona il repository `BurracoOnLine`.
4. Render rileverà automaticamente il file `render.yaml` (`burraco-online-server`, runtime Docker, `dockerfilePath: ./Dockerfile`, regione `frankfurt`, piano `free`, health check `/health`).
5. Conferma cliccando **Apply** e attendi la fine del primo build Docker (qualche minuto la prima volta).

> Ogni successivo `git push` sul branch principale aggiornerà automaticamente il server.

## 3. Verifica che il server e la PWA siano attivi
Apri nel browser:
- `https://<tuo-servizio>.onrender.com/` → apre direttamente la **PWA Burraco Online** (giocabile subito da iPhone, Android e PC e installabile su schermata Home).
- `https://<tuo-servizio>.onrender.com/api/info` → mostra info del servizio e path `/ws` e `/health`.
- `https://<tuo-servizio>.onrender.com/health` → risponde `{"status":"ok","rooms":0,"players":0}`.

### Cross-play e link d'invito (PWA ↔ App Android)
La PWA e l'app Android usano lo stesso server e le stesse stanze:
- In una stanza privata sulla PWA premi **Invita** per copiare un link diretto `https://<tuo-servizio>.onrender.com/?join=CODICE` (comodo da inviare su WhatsApp).
- Su iPhone (Safari): tocca **Condividi → Aggiungi alla schermata Home**.
- Su Android (Chrome): tocca il tasto **Installa** nella Home o il menu browser **Installa app**.

## 4. Collega l'app Android al server
Hai due opzioni:
- **Da app (subito):** apri **Burraco Online** → tocca l'icona ingranaggio (⚙) nella Home → inserisci `https://<tuo-servizio>.onrender.com` (oppure `wss://<tuo-servizio>.onrender.com/ws`). L'app converte automaticamente `https://` in `wss://` e aggiunge `/ws`.
- **Come URL predefinito nell'APK per gli amici:** prima di compilare l'APK da condividere, sostituisci `"ws://10.0.2.2:8080/ws"` in `app/src/main/java/com/example/burracoonline/ui/BurracoViewModel.kt` con `"wss://<tuo-servizio>.onrender.com/ws"`.

## 5. Comportamento del piano Free di Render
- **Sleep per inattività:** dopo **15 minuti** senza connessioni/messaggi attivi, il container si mette in pausa.
- **Cold start:** il primo giocatore che si connette dopo lo sleep attende circa **~50 secondi** per il risveglio (il client Android usa un timeout di connessione esteso a `65s`).
- **Partite in corso:** i ping WebSocket automatici ogni `20s` mantengono sveglio il server finché ci sono giocatori connessi.
- **Upgrade opzionale:** per eliminare del tutto lo sleep e il cold start, su Render basta passare al piano **Starter** (\$7/mese).
