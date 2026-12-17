Master Engineering Plan (English Specification for Implementation Model)
1. Project Objective & Non-Negotiable Anti-Cheat / Riot Policy Guardrails
Build a two-part LAN companion system (Desktop Companion App + Native Android App) that allows a League of Legends player to remotely perform pre-game lobby actions from their Android phone over their home Wi-Fi network after a one-time QR pairing:
 * Accept or decline a match (ReadyCheck).
 * Declare champion intent (hover), ban, pick, lock in champions, accept/decline pick-order swaps and champion trades, and swap ARAM bench champions.
* Change Summoner Spells (Slots D and F).
 * Switch, edit, and apply Rune Pages (Primary tree, Secondary tree, and live Stat Shards).
CRITICAL SAFETY CONTRACT (Vanguard & Riot ToS Compliance)
You MUST enforce the following rules across every module. Violating any rule risks triggering Riot Vanguard or violating Riot Games' Third-Party Applications policy:
 * LCU Loopback API ONLY: Communicate solely with the League Client Update (LCU) local REST & WebSocket server bound to 127.0.0.1.
 * ZERO Game Process or Memory Interaction: NEVER open handles to, read memory from, write memory to, inject DLLs into, hook, or attach debuggers to League of Legends.exe, LeagueClient.exe, LeagueClientUx.exe, or any Riot process. As of October 6, 2026, Vanguard blocks game memory access for unknown third-party apps.
 * Lockfile-Only Discovery (No Process Inspection): Discover the LCU port and auth token exclusively by watching and reading the plain-text lockfile on disk (located via %PROGRAMDATA%\Riot Games\RiotClientInstalls.json, default paths, or user-selected directory). DO NOT run wmic, PowerShell process scraping, or OpenProcess calls to read command-line arguments of Riot processes.
 * ZERO Input Simulation / Overlays: Never use SendInput, Win32 UI automation, screen capture, OCR, or in-game DirectX/Vulkan overlays.
 * 100% Manual User-Triggered Actions (NO Automation/Botting): Every LCU write call (accept, decline, ban, pick, lock-in, spell change, rune save) MUST originate from an explicit user tap in the Android UI. STRICTLY FORBIDDEN: Auto-accept, auto-ban, auto-pick, auto-dodge, or scheduled/macro actions.
 * Respect Champion Select Anonymity: Never attempt to resolve or expose hidden summoner names/Riot IDs in Ranked Solo/Duo champion select or Streamer Mode. Display anonymized placeholders (Ally 1..Ally 5) exactly as provided by the LCU session payload.
 * Pre-Game Scope Enforcement: When the LCU gameflow phase transitions to Loading, InProgress, or Reconnect, the Desktop bridge MUST disable all write endpoints (returning 409 Conflict) and enter passive read-only idle mode.
 * Distribution Notice: Include a clear README disclaimer stating that while local LCU API interaction without memory tampering or automation does not trigger Vanguard, LCU endpoints are officially unsupported by Riot and public distribution requires registration and approval on the Riot Developer Portal.
2. System Architecture
+-------------------------------------------------------------------+
|                        Desktop PC (LAN)                           |
|                                                                   |
|  +-----------------------+       HTTPS/WSS (127.0.0.1:<lcu_port>) |
|  | League of Legends     | <====================================> |
|  | Client (LCU)          |       Reads lockfile on disk only    |
|  +-----------------------+                                        |
|                                               |                   |
|  +--------------------------------------------+----------------+  |
|  | Desktop Companion (Tauri v2 + Rust)                         |  |
|  |  - Lockfile Watcher (notify 9)                              |  |
|  |  - LCU Bridge (REST + WAMP WebSocket Client)                |  |
|  |  - State Normalizer & Pre-Game Safety Gate                  |  |
|  |  - Local TLS Server (Axum 0.8.9 + rustls, ECDSA P-256)      |  |
|  |  - mDNS Broadcaster (_lolremote._tcp.local.)                |  |
|  |  - Minimal Tray UI (QR Pairing, Paired Devices, Path Setup) |  |
|  +--------------------------------------------+----------------+  |
+-----------------------------------------------|-------------------+
                                                |
                   Same Local Wi-Fi (LAN)       |  WSS + HTTPS (TLS pinned
mDNS Discovery (_lolremote)  |  to QR cert fingerprint +
                                                |  Bearer Token Auth)
                                                |
+-----------------------------------------------|-------------------+
|                     Android Phone (LAN)       v                   |
|  +-------------------------------------------------------------+  |
|  | Native Android App (Kotlin 2.5 + Jetpack Compose 1.13)      |  |
|  |  - Google Code Scanner (One-Time QR Pairing)                |  |
|  |  - NsdManager (Zero-Config LAN IP Discovery)                |  |
|  |  - OkHttp 5.5.1 (Pinned TLS + Auto-Reconnecting WSS)        |  |
|  |  - Encrypted DataStore + Tink (Token & Cert Fingerprint)    |  |
|  |  - Foreground Service (ReadyCheck Alert + Vibration/Sound)  |  |
|  |  - Data Dragon + LCU Perk Asset Cache (Coil 3)              |  |
|  +-------------------------------------------------------------+  |
+-------------------------------------------------------------------+

3. Verified Tech Stack & Latest Library Versions (December 2026)
3.1 Desktop Companion (desktop/)
 * Runtime / Toolchain: Rust 1.91+ (Edition 2024), Node.js 22.12+
 * App Framework: tauri = "2.13.1" (feature tray-icon), tauri-build = "2.8.1", @tauri-apps/api = "2.13.0", @tauri-apps/cli = "2.13.1"
 * Tauri Plugins:
   * tauri-plugin-autostart = "2.7.0"
   * tauri-plugin-store = "2.5.1"
   * tauri-plugin-dialog = "2.9.0" (manual League folder picker fallback)
   * tauri-plugin-single-instance = "2.5.5"
   * tauri-plugin-log = "2.10.2"
 * Async & Local LAN Server:
   * tokio = { version = "1.54.2", features = ["full"] }
   * axum = { version = "0.8.9", features = ["ws"] }
   * axum-server = { version = "0.7", features = ["tls-rustls"] } (or latest compatible 0.7/0.8 release supporting Axum 0.8 + rustls with aws-lc-rs)
   * tower-http = { version = "0.7", features = ["trace", "limit"] }
 * LCU Loopback Client:
   * reqwest = { version = "0.13.5", features = ["json", "rustls-tls"] }
   * tokio-tungstenite = { version = "0.30.0", features = ["rustls-tls-native-roots"] }
 * LAN Discovery, TLS, File Watching, Utilities:
   * mdns-sd = "0.19" (service type _lolremote._tcp.local.)
   * rcgen = "0.14.12" (ECDSA P-256 self-signed cert generation)
   * notify = "9" (filesystem watching for lockfile)
   * serde / serde_json (1.x), uuid (1.x), rand, sha2, base64, local-ip-address, zeroize
 * Minimal Desktop UI: React 19.x, TypeScript, Vite 8.4.4, qrcode.react (SVG QR rendering).
3.2 Android App (android/)
 * Build System: Android Gradle Plugin 9.5.0 (minimum 9.2.0 required for Compose 1.13 / API 37), Gradle 9.4.1+, JDK 17, Kotlin 2.5.0
 * SDK Targets: compileSdk = 37, targetSdk = 37, minSdk = 26 (Android 8.0+)
 * UI & Navigation:
   * Jetpack Compose BOM: androidx.compose:compose-bom:2026.11.01 (Compose 1.13 + Material 3 1.5)
   * Navigation: androidx.navigation3:navigation3-runtime:1.2.2 & androidx.navigation3:navigation3-ui:1.2.2
   * Lifecycle: androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1 & androidx.lifecycle:lifecycle-runtime-compose:2.11.1
 * Networking & Serialization:
   * com.squareup.okhttp3:okhttp:5.5.1 (HTTP + WebSocket + custom certificate fingerprint pinning)
   * org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0
   * org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0
 * Images & Assets:
   * io.coil-kt.coil3:coil-compose:3.7.0 & io.coil-kt.coil3:coil-network-okhttp:3.7.0
 * QR Scanning (No Camera Permission Required):
   * com.google.android.gms:play-services-code-scanner:16.1.0
 * Encrypted Local Persistence:
   * androidx.datastore:datastore-preferences:1.3.0
   * androidx.datastore:datastore-tink:1.3.0 (AEAD encryption for paired tokens & pinned certs)
 * Dependency Injection:
   * com.google.dagger:hilt-android:2.61 + KSP compiler + androidx.hilt:hilt-navigation-compose
* LAN Discovery: Built-in Android android.net.nsd.NsdManager (zero external dependencies).
4. Monorepo Directory Structure
lol-lan-companion/
├── protocol/
│   └── schema.md                     # Canonical REST & WebSocket contract
├── desktop/
│   ├── package.json
│   ├── vite.config.ts
│   ├── src/                          # Minimal React UI (Tray window)
│   │   ├── App.tsx                   # Status, QR Pairing modal, Paired devices, Settings
│   │   └── components/
│   └── src-tauri/
│       ├── Cargo.toml
│       ├── tauri.conf.json
│       └── src/
│           ├── main.rs
│           ├── lib.rs
│           ├── config/               # Persistent TLS cert, serverId, paired devices store
│           ├── lcu/
│           │   ├── lockfile.rs       # Disk-only lockfile locator & notify watcher
│           │   ├── http.rs           # Loopback HTTPS client (Basic Auth riot:<pass>)
│           │   ├── ws.rs             # Loopback WAMP WebSocket subscriber
│           │   └── models.rs         # Raw LCU DTOs
│           ├── domain/
│           │   ├── state.rs          # Normalized AppState + Pre-Game Safety Gate
│           │   ├── champ_select.rs   # Action ID resolution, hover/ban/pick validation
│           │   └── runes.rs          # Safe editable rune page CRUD & stat shard sync
│           └── lan/
│               ├── tls.rs            # ECDSA P-256 cert gen + SHA-256 fingerprint
│               ├── mdns.rs           # _lolremote._tcp.local. broadcaster
│               ├── auth.rs           # One-time pairing + SHA-256 hashed Bearer tokens
│               └── server.rs         # Axum HTTPS/WSS router & broadcast hub
└── android/
    ├── gradle/libs.versions.toml     # Centralized Version Catalog
    ├── build.gradle.kts
    └── app/src/main/java/com/lolremote/
        ├── MainActivity.kt
        ├── di/                       # Hilt modules (OkHttp, DataStore, NsdManager)
        ├── data/
        │   ├── storage/              # Tink-encrypted PairedServerStore & RunePresetStore
        │   ├── discovery/            # NsdManager LAN resolver
        │   ├── network/              # Pinned TLS SocketFactory, REST + WS client
        │   ├── assets/               # Data Dragon versioner + champion/spell/rune cache
        │   └── protocol/             # Kotlinx Serializable DTOs matching protocol/schema.md
        ├── service/
        │   └── CompanionForegroundService.kt  # Keeps WS alive in queue + ReadyCheck alerts
        └── ui/
            ├── navigation/           # Navigation 3 routes
            ├── pairing/              # QR scanner + Manual IP fallback + Paired server screen
            ├── lobby/                # Idle / Matchmaking status screen
            ├── readycheck/           # Full-screen ReadyCheck overlay with countdown + Accept/Decline
            ├── champselect/          # Teams, Bans, Timer, Searchable Champion Grid, Swaps, ARAM bench
            ├── spells/               # D/F Summoner Spell bottom sheet
            └── runes/                # Rune page switcher + Full interactive Rune & Shard editor

5. Security, One-Time Pairing & LAN Discovery Flow
5.1 First-Run Identity Provisioning (Desktop)
 * On initial launch, Desktop generates:
   * serverId: UUID v4.
   * An ECDSA P-256 self-signed X.509 certificate valid for 10 years (rcgen) with SANs including local IPv4 addresses and lolremote.local.
   * certFingerprintSha256: uppercase hex SHA-256 hash of the DER-encoded certificate.
 * Persist cert, private key, and serverId inside the OS app-data directory with user-only file permissions.
 * Bind the Axum HTTPS/WSS server on 0.0.0.0:<port> (default 38443, configurable; prompt/document Windows Defender Firewall Private Network rule).
5.2 One-Time QR Pairing Flow
 * User clicks "Pair New Phone" in the Desktop UI.
* Desktop generates a cryptographically random 32-byte pairingCode (valid for 120 seconds, single-use).
 * Desktop displays a QR code encoding:
   {
  "v": 1,
  "serverId": "550e8400-e29b-41d4-a716-446655440000",
  "ip": "192.168.1.42",
  "port": 38443,
  "fp": "A1B2C3...64HEXCHARS",
  "code": "base64url-one-time-pairing-code"
}

 * Android scans the QR via GmsBarcodeScanning.
 * Android builds an OkHttpClient whose X509TrustManager strictly pins the server certificate's SHA-256 DER digest to fp (rejecting any other cert; hostname verifier validates pinned cert match for local RFC-1918 LAN IPs).
 * Android sends POST https://<ip>:<port>/api/v1/pair with {"pairingCode": "...", "deviceName": "Pixel 9"}.
 * Desktop validates and consumes pairingCode, generates a 256-bit authToken + deviceId, stores SHA256(authToken) in its paired devices store, and returns {"deviceId": "...", "authToken": "...", "serverName": "DESKTOP-PC"}.
 * Android saves {serverId, serverName, lastIp, port, fp, deviceId, authToken} using androidx.datastore:datastore-tink:1.3.0.
5.3 Zero-Config Subsequent Reconnection
 * Desktop continuously broadcasts mDNS service _lolremote._tcp.local. with TXT records: serverId=<uuid>, v=1.
 * When Android opens (or reconnects), it runs both in parallel:
   * NsdManager.discoverServices("_lolremote._tcp.", ...) filtering for the saved serverId to get the current LAN IP/port (handles DHCP IP changes seamlessly).
   * Direct ping to lastIp:port (instant reconnect if IP didn't change, and works on routers that isolate mDNS multicast).
 * Android opens wss://<resolvedIp>:<port>/api/v1/ws with header Authorization: Bearer <authToken> and pinned fp.
 * Desktop allows revoking any paired phone in one click (invalidates token & closes active WebSocket immediately).
6. LCU API Integration Specification (Desktop Rust Core)
6.1 Lockfile Discovery & Watching
 * Locate lockfile in priority order:
   * User-configured League install path (persisted in Tauri store).
   * Parse %PROGRAMDATA%\Riot Games\RiotClientInstalls.json / %PROGRAMDATA%\Riot Games\Metadata\league_of_legends.live\league_of_legends.live.product_settings.yaml for product_install_full_path.
   * Common fallback paths (C:\Riot Games\League of Legends\lockfile, D:\Riot Games\League of Legends\lockfile, /Applications/League of Legends.app/Contents/LoL/lockfile).
 * Parse colon-delimited content: ProcessName:PID:Port:Password:Protocol.
 * Use notify (v9) to watch the directory for lockfile create/modify/remove events (plus a lightweight 3-second file existence fallback check when League is closed).
 * Authenticate all loopback requests with Authorization: Basic base64("riot:<password>") against [https://127.0.0.1](https://127.0.0.1):<port>.
 * TLS Verification for LCU: configure reqwest and tokio-tungstenite to trust Riot's self-signed certificate strictly for 127.0.0.1 loopback connections only (never disable TLS globally).
6.2 LCU WebSocket Subscription
Connect to wss://127.0.0.1:<port>/ with Basic Auth and subscribe using LCU's WAMP-style frames [5, "<event>"]:
 * OnJsonApiEvent_lol-gameflow_v1_gameflow-phase
 * OnJsonApiEvent_lol-matchmaking_v1_ready-check
 * OnJsonApiEvent_lol-champ-select_v1_session
 * OnJsonApiEvent_lol-perks_v1_pages
 * OnJsonApiEvent_lol-perks_v1_currentpage
On initial LCU connect (and reconnect), perform a full snapshot hydration via HTTP GET on all five resources above plus /lol-champ-select/v1/pickable-champion-ids, /lol-champ-select/v1/bannable-champion-ids, /lol-perks/v1/perks, and /lol-perks/v1/styles.
6.3 Exact LCU Endpoints & Edge-Case Handling
| Feature | LCU Endpoint & Method | Implementation Notes & Edge Cases |
|---|---|---|
| Gameflow Phase | GET /lol-gameflow/v1/gameflow-phase | Phases: None, Lobby, Matchmaking, ReadyCheck, ChampSelect, GameStart, InProgress, WaitingForStats, EndOfGame. Lock all write commands when InProgress/Loading. |
| Ready Check | POST /lol-matchmaking/v1/ready-check/accept<br>POST /lol-matchmaking/v1/ready-check/decline | Only permitted when gameflow == ReadyCheck and playerResponse == "None". Include server epoch timestamp so Android computes accurate remaining countdown. |
| Available Champs | GET /lol-champ-select/v1/pickable-champion-ids<br>GET /lol-champ-select/v1/bannable-champion-ids | Fetch when entering ChampSelect. Determines owned/free-rotation picks vs all bannable champions. |
| Hover (Intent / Preview) | PATCH /lol-champ-select/v1/session/actions/{actionId}<br>Body: {"championId": id, "completed": false} | Dynamically resolve actionId from session.actions (flattened 2D array) where actorCellId == localPlayerCellId and completed == false (match type == "pick" during planning/pick phase, type == "ban" during ban phase). |
| Lock In (Pick or Ban) | PATCH /lol-champ-select/v1/session/actions/{actionId}<br>Body: {"championId": id, "completed": true} | Only execute when isInProgress == true && completed == false. Reject if champion is already banned/picked (except blind/swift modes). Return structured error to Android on 4xx/5xx. |
| Pick-Order Swap & Trades | POST /lol-champ-select/v1/pick-order-swaps/{id}/accept<br>POST /lol-champ-select/v1/pick-order-swaps/{id}/decline<br>POST /lol-champ-select/v1/session/trades/{id}/accept<br>POST /lol-champ-select/v1/session/trades/{id}/decline | Expose incoming swap/trade requests in normalized state so user can accept/decline from phone. |
| ARAM Bench Swap | POST /lol-champ-select/v1/session/bench/swap/{championId} | Enabled only when session.benchEnabled == true. |
| Summoner Spells | PATCH /lol-champ-select/v1/session/my-selection<br>Body: {"spell1Id": id1, "spell2Id": id2} | If user selects a spell already in the other slot, swap slots automatically. Respect Jungle Smite enforcement in Draft/Ranked (show warning/disable replacing Smite if locked by client). |
| Select Rune Page | PUT /lol-perks/v1/currentpage<br>Body: <pageId> (JSON integer) | Works for both custom and Riot preset pages. |
| Save / Edit Rune Page | GET /lol-perks/v1/inventory (slot capacity)<br>DELETE /lol-perks/v1/pages/{editableId}<br>POST /lol-perks/v1/pages | CRITICAL LCU GOTCHA: Direct PUT edits to the active page often fail to refresh the League Client UI. Instead: (1) Find the target editable page (isEditable == true, never delete Riot preset pages where isEditable == false; if all slots are full, recycle a designated editable page or ask user which page to overwrite). (2) Validate selectedPerkIds has exactly 9 IDs: [keystone, primary1, primary2, primary3, secondary1, secondary2, statRow1, statRow2, statRow3]. (3) DELETE the old editable page ID, then POST /lol-perks/v1/pages with {"name": "...", "primaryStyleId": ..., "subStyleId": ..., "selectedPerkIds": [...], "current": true}. |
| Live Stat Shards & Rune Metadata | GET /lol-perks/v1/styles<br>GET /lol-perks/v1/perks | DO NOT hardcode stat shard IDs (e.g., old Armor/MR shards were removed in Season 14). Read the live rune trees and 3×3 stat shard matrix directly from LCU /lol-perks/v1/styles and expose them via Desktop's /api/v1/metadata/perks endpoint so Android is always 100% patch-accurate! |

7. Shared LAN Protocol Specification (protocol/schema.md)
All endpoints (except /api/v1/pair) require Authorization: Bearer <authToken>.
7.1 REST Endpoints (Desktop LAN Server)
 * POST /api/v1/pair — Exchange pairingCode for authToken (unauthenticated, rate-limited to 5 attempts/min).
 * GET /api/v1/health — Returns { serverId, serverName, lcuConnected, gameflowPhase, serverTimeMs }.
 * GET /api/v1/metadata/perks — Returns live rune styles, slots, stat shard rows, and patch version (sourced from LCU + Data Dragon).
 * POST /api/v1/actions/ready-check — Body: {"decision": "accept" | "decline"}.
 * POST /api/v1/actions/champ-select/hover — Body: {"championId": 157}.
 * POST /api/v1/actions/champ-select/lock — Body: {"championId": 157, "actionType": "ban" | "pick"}.
 * POST /api/v1/actions/champ-select/spells — Body: {"spell1Id": 4, "spell2Id": 14}.
 * POST /api/v1/actions/champ-select/swap — Body: {"kind": "pickOrder" | "trade", "id": 12, "decision": "accept" | "decline"}.
 * POST /api/v1/actions/champ-select/bench-swap — Body: {"championId": 81}.
 * PUT /api/v1/actions/runes/select — Body: {"pageId": 123456}.
 * POST /api/v1/actions/runes/apply — Body: {"targetPageId": 123456 | null, "name": "Mobile Page", "primaryStyleId": 8000, "subStyleId": 8200, "selectedPerkIds": [8005, 9111, 9104, 8014, 8226, 8210, 5005, 5008, 5001]}.
(Note: Every action endpoint returns 200 OK with { "ok": true } or structured error { "ok": false, "code": "NOT_YOUR_TURN" | "IN_GAME_LOCKED" | "INVALID_RUNES" | "LCU_DISCONNECTED", "message": "..." }.)
7.2 Server-to-Client WebSocket Events (wss://<ip>:<port>/api/v1/ws)
Envelope format:
```json
{
  "type": "STATE_SNAPSHOT",
  "serverTimeMs": 1797529440000,
  "payload": { ... }
}
```

Message types:
 * STATE_SNAPSHOT: Sent immediately on WS connect and on major phase transitions. Contains { lcuConnected, gameflowPhase, readyCheck, champSelect, runePages, currentRunePageId, pickableChampionIds, bannableChampionIds }.
 * READY_CHECK_UPDATE: Delta update during match pop (state, playerResponse, timerSeconds, timeRemainingMs).
 * CHAMP_SELECT_UPDATE: Normalized draft state (pre-computed localPlayerAction: { actionId, type, isInProgress, completed, championId }, phaseName, phaseEndTimeMs, myTeam with anonymized labels Ally 1..5, theirTeam, myTeamBans, theirTeamBans, mySelection: { spell1Id, spell2Id, championId }, incomingSwap, benchChampionIds).
 * RUNES_UPDATE: Updated list of rune pages + currentRunePageId + ownedPageCount.
 * PING / PONG: Heartbeat every 10 seconds to detect dead Wi-Fi sockets within 15 seconds.

8. Desktop App Specification (desktop/)
Keep the Desktop UI ultra-minimal and tray-first:
 * System Tray:
   * Color-coded tray icon (Gray = League closed, Green = Connected to LCU, Blue = Phone connected).
   * Tray menu: Open Window, Show QR Pairing Code, Start with Windows toggle (tauri-plugin-autostart), Quit.
   * Closing the window minimizes to tray rather than exiting.
 * Main Window (compact ~420×560px):
   * Status Card: League Client status (Connected / Waiting for League Client), Gameflow phase, LAN Server address & mDNS status.
   * Pairing Section: "Generate Pairing QR" button displaying the QR code + 120s countdown + fallback manual connection info (IP, Port, Fingerprint short hash).
   * Paired Devices List: Device name, last seen timestamp, active indicator, and "Revoke" button.
   * Settings Tab: League installation path override (folder picker), custom LAN port, autostart toggle, Firewall setup hint.

9. Android App Specification (android/)
9.1 Connectivity & Foreground Service
 * ConnectionManager (Singleton): Manages StateFlow<ConnectionState> (Unpaired, SearchingLan, Connecting, Connected, Disconnected(reason)). Implements exponential backoff (1s → 2s → 4s → max 10s) and triggers NsdManager re-resolution on socket failure.
 * CompanionForegroundService:
   * User toggles "Active Queue Watch" (or auto-starts while app is open and connected).
   * Keeps the LAN WebSocket alive while the phone screen is off or app is backgrounded during Lobby, Matchmaking, ReadyCheck, and ChampSelect.
   * Uses a high-importance notification channel (MATCH_FOUND_CHANNEL) with sound + custom vibration pattern + full-screen intent when gameflowPhase == ReadyCheck so the user can accept immediately from the lock screen.
   * Automatically stops the foreground service (or drops to low-power state) once gameflowPhase == InProgress to preserve battery.
9.2 Screens & UX Design (Material 3 Dark Gaming Theme)
 * Pairing & Server Screen:
   * Primary CTA: "Scan Desktop QR Code" (uses Google Code Scanner — no camera permission prompt).
   * Secondary option: Manual entry (IP, Port, Fingerprint, Pairing Code) for edge-case networks.
   * Displays paired PC status, "Reconnect Now", and "Unpair".
 * Lobby / Queue Waiting Screen:
   * Displays live status (Waiting for League Client, In Lobby, In Queue — Listening for Match...).
   * Quick access to edit/manage local Rune Presets while waiting in queue.
 * Ready Check Overlay (Modal / Full-Screen):
   * Circular progress countdown synced via serverTimeMs.
   * Large tactile ACCEPT (green) and DECLINE (red) buttons with haptic feedback and disabled state once tapped to prevent double-submission.
 * Champion Select Screen (Core Workspace):
   * Top Header: Current phase (PLANNING, BANNING, PICKING, FINALIZATION) + synced countdown bar + highlight banner when it is YOUR TURN (with haptic buzz).
   * Bans Bar: Compact row of 5 Ally bans + 5 Enemy bans (champion square icons via Coil 3).
   * Draft Board: Collapsible/compact 5v5 strip showing assigned positions, hovered/locked champions, and Summoner Spells (strictly anonymized Ally 1..5).
   * Incoming Trade / Swap Banner: Appears dynamically if a teammate offers a pick-order swap or champion trade (Accept/Decline buttons).
   * ARAM Bench Strip: Appears only when benchEnabled == true.
   * Champion Selector:
     * Instant search bar + role filter chips (Top, Jungle, Mid, Bot, Support, Owned).
     * Grid of champion icons; already banned/picked champions dimmed with badge.
     * Tapping a champion immediately triggers Hover (PATCH .../actions/{id} with completed: false).
     * Sticky bottom action button: "LOCK IN [Champion]" or "BAN [Champion]" (enabled only during your active turn; prevents accidental lock-ins via clear visual state).
   * Bottom Loadout Bar: Displays active Summoner Spells (D & F icons — tap to open Spell Picker Sheet) and active Rune Page name + Keystone icon (tap to open Rune Editor Sheet).
 * Summoner Spell Bottom Sheet:
   * 2-slot toggle (D / F) + grid of valid spells for the current game mode (SummonerFlash, SummonerDot, SummonerTeleport, SummonerSmite, SummonerHeal, SummonerBarrier, SummonerExhaust, SummonerBoost, SummonerHaste, SummonerSnowball for ARAM).
 * Rune Page Switcher & Interactive Editor:
   * Tab 1 — Client Pages: List of pages currently on the League Client (tap to activate via PUT /api/v1/actions/runes/select).
   * Tab 2 — Editor:
     * Primary Tree selector (5 trees) → Keystone row (3–4 icons) + 3 minor rows (1 pick per row).
     * Secondary Tree selector (4 remaining trees) → 3 minor rows enforcing Riot's exact rule (exactly 2 runes from 2 different rows; selecting a 3rd rotates out the oldest selection cleanly).
     * Stat Shards section (3 rows × 3 shards populated dynamically from /api/v1/metadata/perks).
     * "Apply to Client" button (sends POST /api/v1/actions/runes/apply) + "Save as Phone Preset" button (stored locally in DataStore for 1-tap reuse in future games).
9.3 Static Asset Caching (Data Dragon)
 * On launch (when internet is available), fetch https://ddragon.leagueoflegends.com/api/versions.json and cache the latest patch's champion.json and summoner.json locally on disk.
 * Load champion portraits and spell icons via Coil 3 with persistent disk cache (https://ddragon.leagueoflegends.com/cdn/{version}/img/champion/{id}.png, etc.).
 * Load rune icons via Data Dragon CDN (https://ddragon.leagueoflegends.com/cdn/img/{iconPath}) mapped against the live /api/v1/metadata/perks response from Desktop so rune IDs never desync on patch day.

10. Phased Implementation Plan
Execute in strict sequential phases, verifying each milestone before advancing:
 * Phase 1 — Shared Protocol & Project Scaffolding:
   * Write protocol/schema.md with exact JSON examples for every REST request/response and WebSocket event.
   * Initialize desktop/ (Tauri v2 + Rust + Vite/React) and android/ (AGP 9.5 + Kotlin 2.5 + Compose BOM 2026.11.01 + Version Catalog).
 * Phase 2 — Desktop LCU Bridge & Safety Gate:
   * Implement disk-only lockfile locator + notify watcher.
   * Implement loopback HTTPS + WAMP WebSocket client with unit tests against recorded LCU JSON fixtures.
   * Implement normalized state machine, actionId resolver, safe rune page delete-and-recreate workflow, and the InProgress write-lock safety gate.
 * Phase 3 — Desktop LAN Server, TLS, Pairing & Tray UI:
   * Implement rcgen cert persistence, SHA-256 fingerprinting, mdns-sd broadcaster, one-time QR pairing endpoint, Bearer auth middleware, and Axum HTTPS/WSS broadcast hub.
   * Build minimal Tauri React UI (status, QR display, device revocation, League path picker, tray menu).
 * Phase 4 — Android Pairing, Discovery & Live Transport:
   * Implement Tink-encrypted DataStore, Google Code Scanner QR flow, NsdManager discovery, OkHttp pinned-TLS WebSocket client with heartbeat/backoff, and CompanionForegroundService.
 * Phase 5 — Android Pre-Game Features (UI & State):
   * Implement Data Dragon asset repository + Coil 3 caching.
   * Build Lobby screen, ReadyCheck full-screen overlay + high-priority notification, Champ Select screen (hover, ban, pick, swaps, ARAM bench), Summoner Spell sheet, and full Rune Editor + local presets.
 * Phase 6 — Hardening, Error Handling & Documentation:
   * Handle mid-draft disconnects, dodges (returning from ChampSelect to Matchmaking), rapid turn transitions, clock drift on timers, and Windows Firewall setup guide.

11. Verification & Testing Checklist
 * Anti-Cheat Audit (Mandatory):
   * Verify via static code grep that zero Win32 process/memory APIs (OpenProcess, ReadProcessMemory, SendInput, wmic, CreateRemoteThread) exist anywhere in the repository.
   * Confirm zero auto-accept / auto-pick timers exist; every write call traces directly to an Android UI click handler.
   * Verify all /api/v1/actions/* endpoints return 409 Conflict when gameflowPhase == "InProgress".
 * Protocol & Mock Testing (Without Live Ranked Games):
   * Build a lightweight Mock LCU Mode flag (--mock-lcu) on the Desktop app that simulates Lobby → Matchmaking → ReadyCheck → ChampSelect (Planning → Ban → Pick → Finalization) → InProgress so the entire Android UX can be tested end-to-end without queuing into real matches.
 * Practice Tool / Custom Game Live Test:
   * Test QR pairing, DHCP IP change recovery via mDNS, ReadyCheck notification with locked phone screen, champion hover/ban/pick, spell swap, and live rune page creation in a Custom Game / Practice Tool lobby.
   * Confirm League Client UI immediately reflects the newly created rune page and selected summoner spells.
 * Security Verification:
   * Confirm Android refuses connection if Desktop TLS certificate changes (pinning check).
   * Confirm revoking a device in Desktop UI immediately terminates its WebSocket and rejects further requests with 401 Unauthorized.
