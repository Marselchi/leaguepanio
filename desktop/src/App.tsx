import { useCallback, useEffect, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { open } from "@tauri-apps/plugin-dialog";
import { QRCodeSVG } from "qrcode.react";

interface PairedDeviceView {
  deviceId: string;
  deviceName: string;
  createdAtMs: number;
  lastSeenMs: number;
  isConnected: boolean;
}

interface DashboardState {
  serverId: string;
  serverName: string;
  lanIp: string;
  lanPort: number;
  certFingerprint: string;
  certFingerprintShort: string;
  lcuConnected: boolean;
  gameflowPhase: string;
  mdnsActive: boolean;
  mdnsStatus: string;
  leaguePath: string | null;
  mockMode: boolean;
  autostartEnabled: boolean;
  connectedPhonesCount: number;
  pairedDevices: PairedDeviceView[];
}

interface QrPairingPayload {
  v: number;
  serverId: string;
  ip: string;
  port: number;
  fp: string;
  code: string;
}

interface ActivePairingSession {
  payload: QrPairingPayload;
  expiresAtMs: number;
}

const MOCK_PHASES = [
  "Lobby",
  "Matchmaking",
  "ReadyCheck",
  "ChampSelectPlanning",
  "ChampSelectBan",
  "ChampSelectPick",
  "ChampSelectFinalization",
  "InProgress",
];

function formatRelativeTime(epochMs: number): string {
  const diffSec = Math.max(0, Math.floor((Date.now() - epochMs) / 1000));
  if (diffSec < 60) return "just now";
  if (diffSec < 3600) return `${Math.floor(diffSec / 60)}m ago`;
  if (diffSec < 86400) return `${Math.floor(diffSec / 3600)}h ago`;
  return new Date(epochMs).toLocaleDateString();
}

export default function App() {
  const [tab, setTab] = useState<"dashboard" | "settings">("dashboard");
  const [state, setState] = useState<DashboardState | null>(null);
  const [pairing, setPairing] = useState<ActivePairingSession | null>(null);
  const [pairingDeviceCountBaseline, setPairingDeviceCountBaseline] = useState<number>(0);
  const [secondsLeft, setSecondsLeft] = useState(0);
  const [leaguePathInput, setLeaguePathInput] = useState("");
  const [lanPortInput, setLanPortInput] = useState("38443");
  const [saving, setSaving] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  const loadState = useCallback(async () => {
    try {
      const dto = await invoke<DashboardState>("get_dashboard_state");
      setState(dto);
      setLeaguePathInput(dto.leaguePath ?? "");
      setLanPortInput(String(dto.lanPort));
    } catch (err) {
      setErrorMsg(String(err));
    }
  }, []);

  const handleGenerateQr = useCallback(async () => {
    setErrorMsg(null);
    try {
      const session = await invoke<ActivePairingSession>("generate_pairing_qr");
      setPairingDeviceCountBaseline(state?.pairedDevices.length ?? 0);
      setPairing(session);
      setTab("dashboard");
    } catch (err) {
      setErrorMsg(String(err));
    }
  }, [state?.pairedDevices.length]);

  useEffect(() => {
    void loadState();

    const unlistenState = listen<DashboardState>("desktop-state-updated", (event) => {
      setState(event.payload);
      setPairing((prev) => {
        if (!prev) return null;
        return event.payload.pairedDevices.length > pairingDeviceCountBaseline
          ? null
          : prev;
      });
    });
    const unlistenQr = listen("open-qr-pairing", () => {
      void handleGenerateQr();
    });

    return () => {
      void unlistenState.then((fn) => fn());
      void unlistenQr.then((fn) => fn());
    };
  }, [loadState, handleGenerateQr, pairingDeviceCountBaseline]);

  useEffect(() => {
    if (!pairing) {
      setSecondsLeft(0);
      return;
    }

    const updateTimer = () => {
      const rem = Math.max(0, Math.ceil((pairing.expiresAtMs - Date.now()) / 1000));
      setSecondsLeft(rem);
      if (rem === 0) {
        setPairing(null);
      }
    };

    updateTimer();
    const timer = window.setInterval(updateTimer, 500);
    return () => window.clearInterval(timer);
  }, [pairing]);

  const handleRevoke = async (deviceId: string) => {
    setErrorMsg(null);
    try {
      await invoke("revoke_device", { deviceId });
      await loadState();
    } catch (err) {
      setErrorMsg(String(err));
    }
  };

  const handleBrowseLeagueDir = async () => {
    setErrorMsg(null);
    try {
      const selected = await open({
        directory: true,
        multiple: false,
        title: "Select League of Legends Folder",
      });
      if (typeof selected === "string") {
        setLeaguePathInput(selected);
      }
    } catch (err) {
      setErrorMsg(String(err));
    }
  };

  const handleSaveSettings = async () => {
    setErrorMsg(null);
    const trimmedPort = lanPortInput.trim();
    if (!/^\d+$/.test(trimmedPort)) {
      setErrorMsg("LAN port must be an integer between 1024 and 65535.");
      return;
    }
    const parsedPort = Number(trimmedPort);
    if (!Number.isInteger(parsedPort) || parsedPort < 1024 || parsedPort > 65535) {
      setErrorMsg("LAN port must be an integer between 1024 and 65535.");
      return;
    }
    setSaving(true);
    try {
      const updated = await invoke<DashboardState>("update_settings", {
        leaguePath: leaguePathInput.trim() || null,
        lanPort: parsedPort,
      });
      setState(updated);
      setLeaguePathInput(updated.leaguePath ?? "");
      setLanPortInput(String(updated.lanPort));
    } catch (err) {
      setErrorMsg(String(err));
    } finally {
      setSaving(false);
    }
  };

  const handleToggleAutostart = async (checked: boolean) => {
    setErrorMsg(null);
    try {
      await invoke("set_autostart", { enabled: checked });
      await loadState();
    } catch (err) {
      setErrorMsg(String(err));
    }
  };

  const handleMockPhase = async (phase: string) => {
    setErrorMsg(null);
    try {
      const updated = await invoke<DashboardState>("mock_set_phase", { phase });
      setState(updated);
    } catch (err) {
      setErrorMsg(String(err));
    }
  };

  const statusDotClass = !state
    ? "gray"
    : state.connectedPhonesCount > 0
      ? "blue"
      : state.lcuConnected
        ? "green"
        : "gray";

  const statusText = !state
    ? "Loading..."
    : state.lcuConnected
      ? "Connected to League Client"
      : "Waiting for League Client";

  return (
    <div className="app">
      <header className="header">
        <div className="title-group">
          <h1 className="title">LoL LAN Companion</h1>
          {state?.mockMode && <span className="badge">MOCK LCU</span>}
        </div>
        <nav className="tabs">
          <button
            className={`tab-btn ${tab === "dashboard" ? "active" : ""}`}
            onClick={() => setTab("dashboard")}
          >
            Status
          </button>
          <button
            className={`tab-btn ${tab === "settings" ? "active" : ""}`}
            onClick={() => setTab("settings")}
          >
            Settings
          </button>
        </nav>
      </header>

      {errorMsg && <div className="error-banner">{errorMsg}</div>}

      {tab === "dashboard" ? (
        <>
          <section className="card">
            <div className="status-row">
              <div className="status-pill">
                <span className={`dot ${statusDotClass}`} />
                <span>{statusText}</span>
              </div>
              <span className="badge">{state?.gameflowPhase ?? "None"}</span>
            </div>

            {state && (
              <div className="meta-grid">
                <div className="meta-item">
                  <span className="meta-label">LAN Server (HTTPS/WSS)</span>
                  <span className="meta-value">
                    {state.lanIp}:{state.lanPort}
                  </span>
                </div>
                <div className="meta-item">
                  <span className="meta-label">mDNS Discovery</span>
                  <span className="meta-value">
                    {state.mdnsActive ? "_lolremote._tcp.local." : "Fallback IP"}
                  </span>
                </div>
                <div className="meta-item">
                  <span className="meta-label">TLS Fingerprint</span>
                  <span className="meta-value">{state.certFingerprintShort}...</span>
                </div>
                <div className="meta-item">
                  <span className="meta-label">Active Phones</span>
                  <span className="meta-value">{state.connectedPhonesCount}</span>
                </div>
              </div>
            )}
          </section>

          {state?.mockMode && (
            <section className="card">
              <div className="card-header">
                <h2 className="card-title">Mock LCU Phase Simulator</h2>
              </div>
              <div className="mock-grid">
                {MOCK_PHASES.map((phase) => (
                  <button
                    key={phase}
                    className="btn mock-btn"
                    onClick={() => void handleMockPhase(phase)}
                  >
                    {phase}
                  </button>
                ))}
              </div>
            </section>
          )}

          <section className="card">
            <div className="card-header">
              <h2 className="card-title">Phone Pairing</h2>
              <button className="btn btn-primary" onClick={() => void handleGenerateQr()}>
                {pairing ? "Regenerate QR" : "Pair New Phone"}
              </button>
            </div>

            {pairing ? (
              <div className="qr-box">
                <div className="qr-frame">
                  <QRCodeSVG
                    value={JSON.stringify(pairing.payload)}
                    size={164}
                    level="M"
                  />
                </div>
                <div className="meta-label">
                  Expires in <span className="mono">{secondsLeft}s</span> (single-use)
                </div>
                <div className="manual-info">
                  <div>
                    IP / Port:{" "}
                    <span className="mono">
                      {pairing.payload.ip}:{pairing.payload.port}
                    </span>
                  </div>
                  <div>
                    FP: <span className="mono">{pairing.payload.fp.slice(0, 16)}...</span>
                  </div>
                  <div>
                    Code: <span className="mono">{pairing.payload.code}</span>
                  </div>
                </div>
              </div>
            ) : (
              <span className="meta-label">
                Click &quot;Pair New Phone&quot; and scan the QR code from the Android app on
                the same Wi-Fi network.
              </span>
            )}
          </section>

          <section className="card">
            <div className="card-header">
              <h2 className="card-title">
                Paired Devices ({state?.pairedDevices.length ?? 0})
              </h2>
            </div>

            {!state || state.pairedDevices.length === 0 ? (
              <span className="meta-label">No phones paired yet.</span>
            ) : (
              <div className="device-list">
                {state.pairedDevices.map((dev) => (
                  <div className="device-row" key={dev.deviceId}>
                    <div className="device-meta">
                      <div className="device-name">
                        <span className={`dot ${dev.isConnected ? "blue" : "gray"}`} />
                        <span>{dev.deviceName}</span>
                      </div>
                      <span className="device-sub">
                        {dev.isConnected ? "Connected" : "Offline"} · Last seen{" "}
                        {formatRelativeTime(dev.lastSeenMs)}
                      </span>
                    </div>
                    <button
                      className="btn btn-danger"
                      onClick={() => void handleRevoke(dev.deviceId)}
                    >
                      Revoke
                    </button>
                  </div>
                ))}
              </div>
            )}
          </section>
        </>
      ) : (
        <section className="card">
          <h2 className="card-title">Desktop Settings</h2>

          <div className="field">
            <label className="meta-label" htmlFor="league-path">
              League of Legends Install Folder (optional override)
            </label>
            <div className="field-row">
              <input
                id="league-path"
                className="input"
                value={leaguePathInput}
                onChange={(e) => setLeaguePathInput(e.target.value)}
                placeholder="Auto-detected via RiotClientInstalls / default paths"
              />
              <button className="btn" onClick={() => void handleBrowseLeagueDir()}>
                Browse
              </button>
            </div>
          </div>

          <div className="field">
            <label className="meta-label" htmlFor="lan-port">
              LAN HTTPS/WSS Port (1024–65535)
            </label>
            <input
              id="lan-port"
              className="input"
              value={lanPortInput}
              onChange={(e) => setLanPortInput(e.target.value)}
            />
          </div>

          <div className="toggle-row">
            <label className="meta-label" htmlFor="autostart-toggle">
              Start with Windows
            </label>
            <input
              id="autostart-toggle"
              type="checkbox"
              checked={state?.autostartEnabled ?? false}
              onChange={(e) => void handleToggleAutostart(e.target.checked)}
            />
          </div>

          <button
            className="btn btn-primary"
            disabled={saving}
            onClick={() => void handleSaveSettings()}
          >
            {saving ? "Saving..." : "Save Settings"}
          </button>

          <div className="hint">
            <strong>Windows Firewall Tip:</strong> Ensure your Wi-Fi network is set to{" "}
            <strong>Private</strong> and allow inbound TCP on port{" "}
            <span className="mono">{state?.lanPort ?? 38443}</span> in Windows Defender
            Firewall so your Android phone can connect over LAN.
          </div>

          <div className="hint">
            <strong>Full Certificate Fingerprint (SHA-256):</strong>
            <div className="mono" style={{ marginTop: 4, wordBreak: "break-all" }}>
              {state?.certFingerprint ?? ""}
            </div>
          </div>
        </section>
      )}
    </div>
  );
}
