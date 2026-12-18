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

const MOCK_PHASES: Array<{ id: string; label: string }> = [
  { id: "Lobby", label: "Лобби" },
  { id: "Matchmaking", label: "Поиск игры" },
  { id: "ReadyCheck", label: "Проверка готовности" },
  { id: "ChampSelectPlanning", label: "Выбор: планирование" },
  { id: "ChampSelectBan", label: "Выбор: бан" },
  { id: "ChampSelectPick", label: "Выбор: пик" },
  { id: "ChampSelectFinalization", label: "Выбор: подготовка" },
  { id: "InProgress", label: "В игре" },
];

const PHASE_LABELS: Record<string, string> = {
  None: "Нет",
  Lobby: "Лобби",
  Matchmaking: "В очереди",
  ReadyCheck: "Матч найден",
  ChampSelect: "Выбор чемпиона",
  GameStart: "Запуск игры",
  Loading: "Загрузка",
  InProgress: "В игре",
  Reconnect: "Переподключение",
  WaitingForStats: "Ожидание статистики",
  EndOfGame: "Конец игры",
};

function formatRelativeTime(epochMs: number): string {
  const diffSec = Math.max(0, Math.floor((Date.now() - epochMs) / 1000));
  if (diffSec < 60) return "только что";
  if (diffSec < 3600) return `${Math.floor(diffSec / 60)} мин. назад`;
  if (diffSec < 86400) return `${Math.floor(diffSec / 3600)} ч. назад`;
  return new Date(epochMs).toLocaleDateString("ru-RU");
}

export default function App() {
  const [tab, setTab] = useState<"dashboard" | "settings">("dashboard");
  const [state, setState] = useState<DashboardState | null>(null);
  const [pairing, setPairing] = useState<ActivePairingSession | null>(null);
  const [pairingDeviceCountBaseline, setPairingDeviceCountBaseline] = useState<number>(0);
  const [secondsLeft, setSecondsLeft] = useState(0);
  const [copiedNotice, setCopiedNotice] = useState<string | null>(null);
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

  const handleCopyText = async (label: string, text: string) => {
    try {
      await navigator.clipboard.writeText(text);
      setCopiedNotice(`Скопировано: ${label}`);
      window.setTimeout(() => setCopiedNotice(null), 2000);
    } catch (err) {
      setErrorMsg(`Не удалось скопировать: ${String(err)}`);
    }
  };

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
        title: "Выберите папку установки League of Legends",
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
      setErrorMsg("Порт LAN должен быть целым числом от 1024 до 65535.");
      return;
    }
    const parsedPort = Number(trimmedPort);
    if (!Number.isInteger(parsedPort) || parsedPort < 1024 || parsedPort > 65535) {
      setErrorMsg("Порт LAN должен быть целым числом от 1024 до 65535.");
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
    ? "Загрузка..."
    : state.lcuConnected
      ? "Клиент League подключён"
      : "Ожидание клиента League";

  const phaseDisplay = state
    ? (PHASE_LABELS[state.gameflowPhase] ?? state.gameflowPhase)
    : "Нет";

  return (
    <div className="app">
      <header className="header">
        <div className="title-group">
          <h1 className="title">LoL LAN Компаньон</h1>
          {state?.mockMode && <span className="badge">MOCK LCU</span>}
        </div>
        <nav className="tabs">
          <button
            className={`tab-btn ${tab === "dashboard" ? "active" : ""}`}
            onClick={() => setTab("dashboard")}
          >
            Статус
          </button>
          <button
            className={`tab-btn ${tab === "settings" ? "active" : ""}`}
            onClick={() => setTab("settings")}
          >
            Настройки
          </button>
        </nav>
      </header>

      {errorMsg && <div className="error-banner">{errorMsg}</div>}
      {copiedNotice && <div className="badge">{copiedNotice}</div>}

      {tab === "dashboard" ? (
        <>
          <section className="card">
            <div className="status-row">
              <div className="status-pill">
                <span className={`dot ${statusDotClass}`} />
                <span>{statusText}</span>
              </div>
              <span className="badge">{phaseDisplay}</span>
            </div>

            {state && (
              <div className="meta-grid">
                <div className="meta-item">
                  <span className="meta-label">LAN-сервер (HTTPS/WSS)</span>
                  <span className="meta-value">
                    {state.lanIp}:{state.lanPort}
                  </span>
                </div>
                <div className="meta-item">
                  <span className="meta-label">Обнаружение mDNS</span>
                  <span className="meta-value">
                    {state.mdnsActive ? "_lolremote._tcp.local." : "Прямой IP"}
                  </span>
                </div>
                <div className="meta-item">
                  <span className="meta-label">Отпечаток TLS</span>
                  <span className="meta-value">{state.certFingerprintShort}...</span>
                </div>
                <div className="meta-item">
                  <span className="meta-label">Активных телефонов</span>
                  <span className="meta-value">{state.connectedPhonesCount}</span>
                </div>
              </div>
            )}
          </section>

          {state?.mockMode && (
            <section className="card">
              <div className="card-header">
                <h2 className="card-title">Симулятор фаз Mock LCU</h2>
              </div>
              <div className="mock-grid">
                {MOCK_PHASES.map((phase) => (
                  <button
                    key={phase.id}
                    className="btn mock-btn"
                    onClick={() => void handleMockPhase(phase.id)}
                  >
                    {phase.label}
                  </button>
                ))}
              </div>
            </section>
          )}

          <section className="card">
            <div className="card-header">
              <h2 className="card-title">Привязка телефона</h2>
              <button className="btn btn-primary" onClick={() => void handleGenerateQr()}>
                {pairing ? "Обновить QR" : "Привязать телефон"}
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
                  Истекает через <span className="mono">{secondsLeft} с</span> (одноразовый)
                </div>
                <div className="manual-info">
                  <div>
                    IP / Порт:{" "}
                    <span className="mono">
                      {pairing.payload.ip}:{pairing.payload.port}
                    </span>
                  </div>
                  <div>
                    Отпечаток TLS (FP):{" "}
                    <div className="mono" style={{ wordBreak: "break-all" }}>
                      {pairing.payload.fp}
                    </div>
                  </div>
                  <div>
                    Код:{" "}
                    <div className="mono" style={{ wordBreak: "break-all" }}>
                      {pairing.payload.code}
                    </div>
                  </div>
                  <div className="field-row" style={{ marginTop: 6 }}>
                    <button
                      className="btn"
                      onClick={() => void handleCopyText("FP", pairing.payload.fp)}
                    >
                      Копировать FP
                    </button>
                    <button
                      className="btn"
                      onClick={() => void handleCopyText("Код", pairing.payload.code)}
                    >
                      Копировать код
                    </button>
                    <button
                      className="btn"
                      onClick={() =>
                        void handleCopyText("QR JSON", JSON.stringify(pairing.payload))
                      }
                    >
                      Копировать JSON
                    </button>
                  </div>
                </div>
              </div>
            ) : (
              <span className="meta-label">
                Нажмите «Привязать телефон» и отсканируйте QR-код в приложении Android в
                той же сети Wi-Fi.
              </span>
            )}
          </section>

          <section className="card">
            <div className="card-header">
              <h2 className="card-title">
                Привязанные устройства ({state?.pairedDevices.length ?? 0})
              </h2>
            </div>

            {!state || state.pairedDevices.length === 0 ? (
              <span className="meta-label">Привязанных телефонов пока нет.</span>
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
                        {dev.isConnected ? "В сети" : "Не в сети"} · Был{" "}
                        {formatRelativeTime(dev.lastSeenMs)}
                      </span>
                    </div>
                    <button
                      className="btn btn-danger"
                      onClick={() => void handleRevoke(dev.deviceId)}
                    >
                      Отозвать
                    </button>
                  </div>
                ))}
              </div>
            )}
          </section>
        </>
      ) : (
        <section className="card">
          <h2 className="card-title">Настройки ПК</h2>

          <div className="field">
            <label className="meta-label" htmlFor="league-path">
              Папка установки League of Legends (необязательно)
            </label>
            <div className="field-row">
              <input
                id="league-path"
                className="input"
                value={leaguePathInput}
                onChange={(e) => setLeaguePathInput(e.target.value)}
                placeholder="Автоопределение через RiotClientInstalls / стандартные пути"
              />
              <button className="btn" onClick={() => void handleBrowseLeagueDir()}>
                Обзор
              </button>
            </div>
          </div>

          <div className="field">
            <label className="meta-label" htmlFor="lan-port">
              Порт LAN HTTPS/WSS (1024–65535)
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
              Запускать вместе с Windows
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
            {saving ? "Сохранение..." : "Сохранить настройки"}
          </button>

          <div className="hint">
            <strong>Подсказка по брандмауэру Windows:</strong> Убедитесь, что профиль
            Wi-Fi установлен как <strong>Частная сеть</strong>, и разрешите входящий TCP на
            порт <span className="mono">{state?.lanPort ?? 38443}</span>, чтобы телефон в
            локальной сети мог подключиться.
          </div>

          <div className="hint">
            <strong>Полный отпечаток сертификата (SHA-256):</strong>
            <div className="mono" style={{ marginTop: 4, wordBreak: "break-all" }}>
              {state?.certFingerprint ?? ""}
            </div>
            {state?.certFingerprint && (
              <button
                className="btn"
                style={{ marginTop: 8 }}
                onClick={() => void handleCopyText("Отпечаток TLS", state.certFingerprint)}
              >
                Копировать полный отпечаток
              </button>
            )}
          </div>
        </section>
      )}
    </div>
  );
}
