# LoL LAN Companion — Canonical Protocol Schema (`v1`)

This document is the single source of truth for the HTTPS REST and WSS WebSocket contract between the **Desktop Companion** (`desktop/`) and **Android App** (`android/`).

---

## 1. Transport, TLS & Discovery

- **Service Discovery (mDNS):** `_lolremote._tcp.local.`
  - TXT records:
    - `serverId=<uuid-v4>`
    - `v=1`
- **Transport:** HTTPS + WSS over local Wi-Fi (LAN) bound to `0.0.0.0:<port>` (default `38443`).
- **TLS:** ECDSA P-256 self-signed X.509 certificate generated once on Desktop first launch.
  - Android strictly pins the uppercase SHA-256 hex digest of the DER-encoded certificate (`fp`, 64 hex chars).
- **Authentication:**
  - All endpoints **except** `POST /api/v1/pair` require `Authorization: Bearer <authToken>`.
  - Unauthenticated or revoked tokens receive `401 Unauthorized` and immediately close any active WebSocket.

---

## 2. One-Time QR Pairing Payload

Desktop encodes this JSON object in the pairing QR code (valid for 120 seconds, single-use):

```json
{
  "v": 1,
  "serverId": "550e8400-e29b-41d4-a716-446655440000",
  "ip": "192.168.1.42",
  "port": 38443,
  "fp": "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90",
  "code": "base64url-one-time-32byte-pairing-code"
}
```

---

## 3. Common Response & Error Envelope

### Action Success (`200 OK`)

```json
{
  "ok": true
}
```

### Action / API Error (`4xx` / `5xx`)

```json
{
  "ok": false,
  "code": "NOT_YOUR_TURN",
  "message": "No active champ select action is currently in progress for the local player."
}
```

#### Canonical Error Codes

| HTTP Status | `code` | Meaning |
|---|---|---|
| `400` | `INVALID_REQUEST` | Malformed JSON or invalid field value |
| `400` | `INVALID_RUNES` | `selectedPerkIds` does not have 9 valid IDs or invalid style/shard combination |
| `400` | `INVALID_ACTION` | Requested action is invalid for current phase (e.g., champ already picked/banned, bench disabled) |
| `401` | `UNAUTHORIZED` | Missing, malformed, or revoked Bearer token |
| `401` | `PAIRING_INVALID` | Pairing code is invalid, already used, or expired |
| `409` | `IN_GAME_LOCKED` | Pre-game safety gate active (`Loading`, `GameStart`, `InProgress`, `Reconnect`) |
| `409` | `NOT_YOUR_TURN` | Action attempted when `isInProgress == false` or wrong phase |
| `429` | `RATE_LIMITED` | Too many pairing attempts (max 5/minute per client IP) |
| `502` | `LCU_ERROR` | LCU loopback returned a 4xx/5xx error (details in `message`) |
| `503` | `LCU_DISCONNECTED` | League Client is not running or lockfile is unavailable |

---

## 4. REST Endpoints

### 4.1 `POST /api/v1/pair` (Unauthenticated, Rate-Limited 5/min)

Exchanges a single-use `pairingCode` for a persistent 256-bit `authToken`.

**Request:**
```json
{
  "pairingCode": "base64url-one-time-32byte-pairing-code",
  "deviceName": "Pixel 9"
}
```

**Response (`200 OK`):**
```json
{
  "deviceId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
  "authToken": "base64url-32byte-bearer-token",
  "serverName": "DESKTOP-PC",
  "serverId": "550e8400-e29b-41d4-a716-446655440000"
}
```

---

### 4.2 `GET /api/v1/health`

Returns server identity, LCU connection state, current gameflow phase, and server epoch timestamp.

**Response (`200 OK`):**
```json
{
  "serverId": "550e8400-e29b-41d4-a716-446655440000",
  "serverName": "DESKTOP-PC",
  "lcuConnected": true,
  "gameflowPhase": "ChampSelect",
  "serverTimeMs": 1797529440000
}
```

---

### 4.3 `GET /api/v1/metadata/perks`

Returns live rune styles, perk definitions, and the 3×3 stat shard matrix sourced directly from LCU (`/lol-perks/v1/styles` and `/lol-perks/v1/perks`), plus the active Data Dragon patch version.

**Response (`200 OK`):**
```json
{
  "patchVersion": "16.24.1",
  "styles": [
    {
      "id": 8000,
      "name": "Precision",
      "iconPath": "/lol-game-data/assets/v1/perk-images/Styles/7201_Precision.png",
      "slots": [
        {
          "type": "kKeyStone",
          "perks": [8005, 8008, 8021, 8010]
        },
        {
          "type": "kMixedRegularSplashable",
          "perks": [9101, 9111, 8009]
        },
        {
          "type": "kMixedRegularSplashable",
          "perks": [9104, 9105, 9103]
        },
        {
          "type": "kMixedRegularSplashable",
          "perks": [8014, 8017, 8299]
        }
      ],
      "statShardRows": [
        [5008, 5005, 5007],
        [5008, 5010, 5001],
        [5011, 5013, 5001]
      ]
    }
  ],
  "perks": [
    {
      "id": 8005,
      "name": "Press the Attack",
      "shortDesc": "Hitting an enemy champion 3 consecutive times deals bonus adaptive damage...",
      "iconPath": "/lol-game-data/assets/v1/perk-images/Styles/Precision/PressTheAttack/PressTheAttack.png"
    }
  ]
}
```

---

### 4.4 `POST /api/v1/actions/ready-check`

Accept or decline a match pop. Only permitted when `gameflowPhase == "ReadyCheck"` and `playerResponse == "None"`.

**Request:**
```json
{
  "decision": "accept"
}
```
(`decision`: `"accept"` | `"decline"`)

**Response (`200 OK`):** `{ "ok": true }`

---

### 4.5 `POST /api/v1/actions/champ-select/hover`

Hover (declare intent / preview) a champion without locking in.

**Request:**
```json
{
  "championId": 157
}
```

**Response (`200 OK`):** `{ "ok": true }`

---

### 4.6 `POST /api/v1/actions/champ-select/lock`

Lock in a pick or ban (`completed: true`). Permitted only when `localPlayerAction.isInProgress == true` and `localPlayerAction.completed == false` and `localPlayerAction.type == actionType`.

**Request:**
```json
{
  "championId": 157,
  "actionType": "pick"
}
```
(`actionType`: `"ban"` | `"pick"`)

**Response (`200 OK`):** `{ "ok": true }`

---

### 4.7 `POST /api/v1/actions/champ-select/spells`

Update D (`spell1Id`) and F (`spell2Id`) Summoner Spells.

**Request:**
```json
{
  "spell1Id": 4,
  "spell2Id": 14
}
```

**Response (`200 OK`):** `{ "ok": true }`

---

### 4.8 `POST /api/v1/actions/champ-select/swap`

Request, accept, decline, or cancel a pick-order swap or champion trade.

**Request:**
```json
{
  "kind": "pickOrder",
  "id": 12,
  "decision": "accept"
}
```
(`kind`: `"pickOrder"` | `"trade"`, `decision`: `"accept"` | `"decline"` | `"request"` | `"cancel"`)

**Response (`200 OK`):** `{ "ok": true }`

---

### 4.9 `POST /api/v1/actions/champ-select/bench-swap`

Swap with an ARAM bench champion (`benchEnabled == true`).

**Request:**
```json
{
  "championId": 81
}
```

**Response (`200 OK`):** `{ "ok": true }`

---

### 4.10 `POST /api/v1/actions/champ-select/reroll`

Reroll the current champion in ARAM (`rerollsRemaining > 0`).

**Request:** `{}`

**Response (`200 OK`):** `{ "ok": true }`

---

### 4.10 `PUT /api/v1/actions/runes/select`

Switch the active rune page on the League Client (custom or Riot preset).

**Request:**
```json
{
  "pageId": 123456
}
```

**Response (`200 OK`):** `{ "ok": true }`

---

### 4.11 `POST /api/v1/actions/runes/apply`

Safely save and activate a rune page using Desktop's delete-and-recreate LCU flow (`DELETE /lol-perks/v1/pages/{editableId}` then `POST /lol-perks/v1/pages` with `current: true`).

**Request:**
```json
{
  "targetPageId": 123456,
  "name": "Mobile Page",
  "primaryStyleId": 8000,
  "subStyleId": 8200,
  "selectedPerkIds": [8005, 9111, 9104, 8014, 8226, 8210, 5005, 5008, 5001]
}
```
- `targetPageId`: nullable integer. If `null`, Desktop uses a free slot (if `ownedPageCount < maxPageCount`) or recycles the first editable page. Riot preset pages (`isEditable == false`) are never deleted.
- `selectedPerkIds`: must contain **exactly 9** perk IDs: `[keystone, primary1, primary2, primary3, secondary1, secondary2, statRow1, statRow2, statRow3]`.

**Response (`200 OK`):**
```json
{
  "ok": true,
  "pageId": 123999
}
```

---

## 5. WebSocket Protocol (`wss://<ip>:<port>/api/v1/ws`)

### 5.1 Envelope Format

Every text frame sent over WebSocket uses this envelope:

```json
{
  "type": "STATE_SNAPSHOT",
  "serverTimeMs": 1797529440000,
  "payload": {}
}
```

### 5.2 Server-to-Client Messages

#### `STATE_SNAPSHOT`
Sent immediately upon WebSocket connection and on major gameflow phase transitions.

```json
{
  "type": "STATE_SNAPSHOT",
  "serverTimeMs": 1797529440000,
  "payload": {
    "lcuConnected": true,
    "gameflowPhase": "ChampSelect",
    "readyCheck": null,
    "champSelect": {
      "phaseName": "BAN_PICK",
      "phaseEndTimeMs": 1797529468000,
      "benchEnabled": false,
      "benchChampionIds": [],
      "localPlayerCellId": 2,
      "localPlayerAction": {
        "actionId": 7,
        "type": "pick",
        "isInProgress": true,
        "completed": false,
        "championId": 157
      },
      "myTeam": [
        {
          "cellId": 0,
          "displayName": "Ally 1",
          "assignedPosition": "top",
          "championId": 86,
          "championPickIntent": 0,
          "spell1Id": 4,
          "spell2Id": 12,
          "isLocalPlayer": false
        }
      ],
      "theirTeam": [
        {
          "cellId": 5,
          "displayName": "Enemy 1",
          "assignedPosition": "",
          "championId": 238,
          "championPickIntent": 0,
          "spell1Id": 0,
          "spell2Id": 0,
          "isLocalPlayer": false
        }
      ],
      "myTeamBans": [122, 53],
      "theirTeamBans": [105, 89],
      "mySelection": {
        "spell1Id": 4,
        "spell2Id": 14,
        "championId": 157,
        "smiteLocked": false
      },
      "incomingSwap": null,
      "availableSwaps": [
        {
          "kind": "pickOrder",
          "id": 55,
          "cellId": 0,
          "targetLabel": "Ally 1",
          "state": "AVAILABLE"
        }
      ]
    },
    "runePages": [
      {
        "id": 123456,
        "name": "Conqueror Bruiser",
        "primaryStyleId": 8000,
        "subStyleId": 8400,
        "selectedPerkIds": [8010, 9111, 9104, 8299, 8444, 8451, 5005, 5008, 5001],
        "isEditable": true,
        "isActive": true,
        "isValid": true
      }
    ],
    "currentRunePageId": 123456,
    "ownedPageCount": 3,
    "maxRunePageCount": 20,
    "pickableChampionIds": [1, 2, 157],
    "bannableChampionIds": [1, 2, 157]
  }
}
```

#### `READY_CHECK_UPDATE`

```json
{
  "type": "READY_CHECK_UPDATE",
  "serverTimeMs": 1797529440000,
  "payload": {
    "state": "InProgress",
    "playerResponse": "None",
    "timerSeconds": 12,
    "timeRemainingMs": 10500
  }
}
```

#### `CHAMP_SELECT_UPDATE`

Payload matches the `champSelect` object inside `STATE_SNAPSHOT`:
- `localPlayerAction`: `{ actionId, type, isInProgress, completed, championId } | null`
- `phaseName`: `"PLANNING" | "BAN_PICK" | "FINALIZATION" | "GAME_STARTING"`
- `phaseEndTimeMs`: Unix epoch milliseconds when the current timer expires
- `myTeam` / `theirTeam`: Strictly anonymized display labels (`"Ally 1"`..`"Ally 5"`, `"Enemy 1"`..`"Enemy 5"`) — never resolve hidden summoner names or Riot IDs
- `incomingSwap`: `{ kind: "pickOrder" | "trade", id: number, requesterLabel: string, championId: number | null, state: string } | null`
- `benchChampionIds`: `number[]`

#### `RUNES_UPDATE`

```json
{
  "type": "RUNES_UPDATE",
  "serverTimeMs": 1797529440000,
  "payload": {
    "runePages": [],
    "currentRunePageId": 123456,
    "ownedPageCount": 3,
    "maxRunePageCount": 20
  }
}
```

### 5.3 Heartbeat (`PING` / `PONG`)

Server sends `PING` every 10 seconds; client responds with `PONG` (and WebSocket protocol Ping/Pong frames are also handled). Sockets that fail to respond within 15 seconds are closed.

```json
{
  "type": "PING",
  "serverTimeMs": 1797529440000,
  "payload": null
}
```

```json
{
  "type": "PONG",
  "serverTimeMs": 1797529440100,
  "payload": null
}
```
