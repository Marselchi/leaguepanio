# LoL LAN Companion

Two-part LAN companion system (**Desktop Companion** + **Native Android App**) for remote pre-game League of Legends lobby actions over home Wi-Fi after a one-time QR pairing:

- **Ready Check:** Accept or decline match popups from your phone.
- **Champion Select:** Hover, ban, pick, lock in champions, accept/decline pick-order swaps and trades, and swap ARAM bench champions.
- **Loadout:** Change Summoner Spells (D/F) and switch, edit, and apply Rune Pages (including live Stat Shards).

---

## Disclaimer & Riot Games Policy Notice

> **Important Distribution Notice:** While interacting locally with the League Client Update (LCU) loopback API (`127.0.0.1`) without memory tampering, process injection, overlays, or input/action automation does not trigger Riot Vanguard, **LCU endpoints are officially unsupported by Riot Games**. Any public distribution of third-party League of Legends companion software requires registration and approval on the **Riot Developer Portal**, and must continue to strictly comply with Riot Games' Third-Party Applications policy (zero automation, zero memory/process interaction, and respect for champion select anonymity).

---

## Monorepo Layout

- `protocol/schema.md` — Canonical HTTPS REST & WSS WebSocket protocol (`v1`).
- `desktop/` — Tauri v2 (Rust + React/TypeScript) Desktop Companion & LCU Bridge.
- `android/` — Native Android app (Kotlin + Jetpack Compose, built via GitHub Actions).

---

## Desktop Companion (`desktop/`)

### Prerequisites (Windows)
- **Node.js** `22.12+` and **pnpm**
- **Rust** `1.91+` (`rustup default stable`)
- **Visual Studio 2022** with **Desktop development with C++** (MSVC v143 + Windows 10/11 SDK + C++ CMake tools)
- **NASM** (`winget install -e --id NASM.NASM`)
- **Microsoft Edge WebView2 Runtime** (pre-installed on Windows 11 / modern Windows 10)

### Development & Testing

```powershell
cd desktop
pnpm install

# Frontend build check
pnpm build

# Run Rust unit tests (LCU lockfile/WAMP parser, safety gate, runes, TLS, auth, LAN server)
cd src-tauri
cargo test

# Run Desktop Companion in development mode
cd ..
pnpm tauri dev

# Run Desktop Companion in Mock LCU mode (test full workflow without live League Client)
pnpm tauri dev -- --mock-lcu
```

### Windows Defender Firewall Setup
1. Ensure your PC's Wi-Fi profile is set to **Private** (Settings → Network & internet → Wi-Fi → Private network).
2. Allow inbound TCP on port **38443** (or your custom configured LAN port) for Private networks when prompted by Windows Defender Firewall, or run in an elevated PowerShell:
   ```powershell
   New-NetFirewallRule -DisplayName "LoL LAN Companion" -Direction Inbound -Protocol TCP -LocalPort 38443 -Profile Private -Action Allow
   ```
