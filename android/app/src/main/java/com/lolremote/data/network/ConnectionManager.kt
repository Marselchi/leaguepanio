package com.lolremote.data.network

import android.os.Build
import com.lolremote.data.discovery.LanDiscoveryManager
import com.lolremote.data.protocol.*
import com.lolremote.data.storage.PairedServerConfig
import com.lolremote.data.storage.PairedServerStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

sealed interface ConnectionState {
    data object Unpaired : ConnectionState
    data object SearchingLan : ConnectionState
    data object Connecting : ConnectionState
    data object Connected : ConnectionState
    data class Disconnected(val reason: String) : ConnectionState
}

@Singleton
class ConnectionManager @Inject constructor(
    private val serverStore: PairedServerStore,
    private val discoveryManager: LanDiscoveryManager,
    private val json: Json
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Unpaired)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _pairedServer = MutableStateFlow<PairedServerConfig?>(null)
    val pairedServer: StateFlow<PairedServerConfig?> = _pairedServer.asStateFlow()

    private val _snapshot = MutableStateFlow<StateSnapshotDto?>(null)
    val snapshot: StateFlow<StateSnapshotDto?> = _snapshot.asStateFlow()

    private val _perksMetadata = MutableStateFlow<PerksMetadataDto?>(null)
    val perksMetadata: StateFlow<PerksMetadataDto?> = _perksMetadata.asStateFlow()

    private val _clockOffsetMs = MutableStateFlow(0L)
    val clockOffsetMs: StateFlow<Long> = _clockOffsetMs.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    @Volatile
    private var activeClient: OkHttpClient? = null

    @Volatile
    private var activeBaseUrl: String? = null

    @Volatile
    private var activeSocket: WebSocket? = null

    private var connectionLoopJob: Job? = null
    private val reconnectSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    init {
        scope.launch {
            serverStore.serverFlow.collect { config ->
                _pairedServer.value = config
                if (config == null) {
                    stopConnectionLoop()
                    _snapshot.value = null
                    _perksMetadata.value = null
                    _connectionState.value = ConnectionState.Unpaired
                } else {
                    startOrRestartLoop(config)
                }
            }
        }
    }

    fun clearError() {
        _lastError.value = null
    }

    fun reconnectNow() {
        reconnectSignal.tryEmit(Unit)
    }

    suspend fun pairWithPayload(payload: QrPairingPayload): Result<PairedServerConfig> {
        return withContext(Dispatchers.IO) {
            runCatching {
                val client = PinnedTls.createPinnedClient(payload.fp)
                val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
                val reqBody = json.encodeToString(
                    PairRequest(
                        pairingCode = payload.code,
                        deviceName = deviceName
                    )
                ).toRequestBody(jsonMediaType)

                val request = Request.Builder()
                    .url("https://${payload.ip}:${payload.port}/api/v1/pair")
                    .post(reqBody)
                    .build()

                client.newCall(request).execute().use { response ->
                    val bodyStr = response.body.string()
                    if (!response.isSuccessful) {
                        val err = runCatching {
                            json.decodeFromString<ActionOkResponse>(bodyStr)
                        }.getOrNull()
                        throw IllegalStateException(
                            err?.message ?: "Ошибка сопряжения (${response.code})"
                        )
                    }

                    val pairResp = json.decodeFromString<PairResponse>(bodyStr)
                    val config = PairedServerConfig(
                        serverId = pairResp.serverId,
                        serverName = pairResp.serverName,
                        lastIp = payload.ip,
                        port = payload.port,
                        fp = payload.fp.uppercase(),
                        deviceId = pairResp.deviceId,
                        authToken = pairResp.authToken
                    )
                    serverStore.saveServer(config)
                    config
                }
            }
        }
    }

    suspend fun unpair() {
        stopConnectionLoop()
        serverStore.clear()
        _snapshot.value = null
        _perksMetadata.value = null
        _connectionState.value = ConnectionState.Unpaired
    }

    private fun startOrRestartLoop(initialConfig: PairedServerConfig) {
        stopConnectionLoop()
        connectionLoopJob = scope.launch {
            var backoffMs = 1000L
            while (isActive) {
                val config = _pairedServer.value ?: break
                val client = PinnedTls.createPinnedClient(config.fp)
                activeClient = client

                _connectionState.value = ConnectionState.SearchingLan
                val resolved = resolveLanEndpoint(client, config)
                if (resolved == null) {
                    _connectionState.value =
                        ConnectionState.Disconnected("ПК недоступен в сети")
                    waitBackoffOrSignal(backoffMs)
                    backoffMs = min(backoffMs * 2, 10_000L)
                    continue
                }

                val (ip, port) = resolved
                if (ip != config.lastIp || port != config.port) {
                    serverStore.updateLastIp(ip, port)
                }

                val baseUrl = "https://$ip:$port"
                activeBaseUrl = baseUrl
                _connectionState.value = ConnectionState.Connecting

                // Fetch live perks & stat shard metadata
                fetchPerksMetadata(client, baseUrl, config.authToken)

                val disconnectReason = awaitWebSocketSession(client, ip, port, config.authToken)
                if (!isActive) break

                if (disconnectReason == "UNAUTHORIZED") {
                    _connectionState.value =
                        ConnectionState.Disconnected("Устройство отозвано на ПК")
                    // Stop hammering when revoked until user repairs or clicks Reconnect
                    reconnectSignal.first()
                    backoffMs = 1000L
                } else {
                    _connectionState.value =
                        ConnectionState.Disconnected(disconnectReason ?: "Отключено")
                    waitBackoffOrSignal(backoffMs)
                    backoffMs = min(backoffMs * 2, 10_000L)
                }
            }
        }
    }

    private suspend fun waitBackoffOrSignal(backoffMs: Long) {
        withTimeoutOrNull(backoffMs) {
            reconnectSignal.first()
        }
    }

    private fun stopConnectionLoop() {
        connectionLoopJob?.cancel()
        connectionLoopJob = null
        activeSocket?.close(1000, "Client shutdown")
        activeSocket = null
        activeClient = null
        activeBaseUrl = null
    }

    /**
     * Run NsdManager discovery and direct lastIp:port probe in parallel.
     */
    private suspend fun resolveLanEndpoint(
        client: OkHttpClient,
        config: PairedServerConfig
    ): Pair<String, Int>? = coroutineScope {
        val directDeferred = async {
            if (probeHealth(client, config.lastIp, config.port, config.authToken)) {
                config.lastIp to config.port
            } else {
                null
            }
        }
        val nsdDeferred = async {
            val found = discoveryManager.discoverServer(config.serverId, timeoutMs = 3500L)
            if (found != null && probeHealth(client, found.host, found.port, config.authToken)) {
                found.host to found.port
            } else {
                null
            }
        }

        val first = directDeferred.await()
        if (first != null) {
            nsdDeferred.cancel()
            return@coroutineScope first
        }
        nsdDeferred.await()
    }

    private fun probeHealth(
        client: OkHttpClient,
        ip: String,
        port: Int,
        token: String
    ): Boolean {
        val req = Request.Builder()
            .url("https://$ip:$port/api/v1/health")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                resp.isSuccessful || resp.code == 401
            }
        }.getOrDefault(false)
    }

    private fun fetchPerksMetadata(client: OkHttpClient, baseUrl: String, token: String) {
        val req = Request.Builder()
            .url("$baseUrl/api/v1/metadata/perks")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        try {
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body.string()
                    if (body.isNotBlank()) {
                        _perksMetadata.value = json.decodeFromString<PerksMetadataDto>(body)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private suspend fun awaitWebSocketSession(
        client: OkHttpClient,
        ip: String,
        port: Int,
        token: String
    ): String? = suspendCancellableCoroutine { cont ->
        val closed = AtomicBoolean(false)
        fun finish(reason: String?) {
            if (closed.compareAndSet(false, true) && cont.isActive) {
                cont.resumeWith(Result.success(reason))
            }
        }

        val request = Request.Builder()
            .url("wss://$ip:$port/api/v1/ws")
            .header("Authorization", "Bearer $token")
            .build()

        val ws = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    _connectionState.value = ConnectionState.Connected
                    _lastError.value = null
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleServerEvent(webSocket, text)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                    finish(if (code == 4001) "UNAUTHORIZED" else reason.ifBlank { "Closed" })
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    finish(reason.ifBlank { "Closed" })
                }

                override fun onFailure(
                    webSocket: WebSocket,
                    t: Throwable,
                    response: Response?
                ) {
                    val reason = when (response?.code) {
                        401 -> "UNAUTHORIZED"
                        else -> t.message ?: "Соединение потеряно"
                    }
                    finish(reason)
                }
            }
        )

        activeSocket = ws
        cont.invokeOnCancellation {
            ws.close(1000, "Cancelled")
        }
    }

    private fun handleServerEvent(ws: WebSocket, raw: String) {
        val env = runCatching { json.decodeFromString<ServerEventEnvelope>(raw) }.getOrNull()
            ?: return

        if (env.serverTimeMs > 0L) {
            _clockOffsetMs.value = env.serverTimeMs - System.currentTimeMillis()
        }

        when (env.type) {
            "STATE_SNAPSHOT" -> {
                val payload = env.payload ?: return
                val snap = runCatching {
                    json.decodeFromJsonElement<StateSnapshotDto>(payload)
                }.getOrNull() ?: return
                val prevLcu = _snapshot.value?.lcuConnected ?: false
                _snapshot.value = snap
                if (snap.lcuConnected && !prevLcu) {
                    val c = activeClient
                    val u = activeBaseUrl
                    val t = _pairedServer.value?.authToken
                    if (c != null && u != null && t != null) {
                        scope.launch { fetchPerksMetadata(c, u, t) }
                    }
                }
            }
            "READY_CHECK_UPDATE" -> {
                val current = _snapshot.value ?: return
                val rc = env.payload?.let {
                    runCatching { json.decodeFromJsonElement<ReadyCheckDto>(it) }.getOrNull()
                }
                _snapshot.value = current.copy(readyCheck = rc)
            }
            "CHAMP_SELECT_UPDATE" -> {
                val current = _snapshot.value ?: return
                val cs = env.payload?.let {
                    runCatching { json.decodeFromJsonElement<ChampSelectDto>(it) }.getOrNull()
                }
                _snapshot.value = current.copy(champSelect = cs)
            }
            "RUNES_UPDATE" -> {
                val current = _snapshot.value ?: return
                val payload = env.payload ?: return
                val upd = runCatching {
                    json.decodeFromJsonElement<RunesUpdateDto>(payload)
                }.getOrNull() ?: return
                _snapshot.value = current.copy(
                    runePages = upd.runePages,
                    currentRunePageId = upd.currentRunePageId,
                    ownedPageCount = upd.ownedPageCount,
                    maxRunePageCount = upd.maxRunePageCount
                )
            }
            "PING" -> {
                val pong = json.encodeToString(
                    ServerEventEnvelope(
                        type = "PONG",
                        serverTimeMs = System.currentTimeMillis() + _clockOffsetMs.value
                    )
                )
                ws.send(pong)
            }
        }
    }

    // --- User-Triggered Pre-Game Actions (100% Manual) ---

    suspend fun sendReadyCheck(decision: String): Result<Unit> =
        postAction("/api/v1/actions/ready-check", ReadyCheckActionRequest(decision))

    suspend fun hoverChampion(championId: Int): Result<Unit> =
        postAction("/api/v1/actions/champ-select/hover", HoverActionRequest(championId))

    suspend fun lockChampion(championId: Int, actionType: String): Result<Unit> =
        postAction(
            "/api/v1/actions/champ-select/lock",
            LockActionRequest(championId, actionType)
        )

    suspend fun updateSummonerSpells(spell1Id: Int, spell2Id: Int): Result<Unit> =
        postAction(
            "/api/v1/actions/champ-select/spells",
            SpellsActionRequest(spell1Id, spell2Id)
        )

    suspend fun respondSwap(kind: String, id: Long, decision: String): Result<Unit> =
        postAction(
            "/api/v1/actions/champ-select/swap",
            SwapActionRequest(kind, id, decision)
        )

    suspend fun benchSwap(championId: Int): Result<Unit> =
        postAction(
            "/api/v1/actions/champ-select/bench-swap",
            BenchSwapActionRequest(championId)
        )

    suspend fun rerollChampion(): Result<Unit> =
        sendAction(
            method = "POST",
            path = "/api/v1/actions/champ-select/reroll",
            bodyJson = "{}"
        )

    suspend fun selectRunePage(pageId: Long): Result<Unit> =
        sendAction(
            method = "PUT",
            path = "/api/v1/actions/runes/select",
            bodyJson = json.encodeToString(SelectRunePageRequest(pageId))
        )

    suspend fun applyRunePage(request: ApplyRunePageRequest): Result<Unit> =
        sendAction(
            method = "POST",
            path = "/api/v1/actions/runes/apply",
            bodyJson = json.encodeToString(request)
        )

    private suspend inline fun <reified T> postAction(path: String, body: T): Result<Unit> =
        sendAction("POST", path, json.encodeToString(body))

    private suspend fun sendAction(method: String, path: String, bodyJson: String): Result<Unit> {
        return withContext(Dispatchers.IO) {
            val client = activeClient
            val baseUrl = activeBaseUrl
            val token = _pairedServer.value?.authToken
            if (client == null || baseUrl == null || token == null) {
                val msg = "Нет подключения к ПК"
                _lastError.value = msg
                return@withContext Result.failure(IllegalStateException(msg))
            }

            runCatching {
                val reqBuilder = Request.Builder()
                    .url("$baseUrl$path")
                    .header("Authorization", "Bearer $token")
                val body = bodyJson.toRequestBody(jsonMediaType)
                when (method) {
                    "PUT" -> reqBuilder.put(body)
                    else -> reqBuilder.post(body)
                }

                client.newCall(reqBuilder.build()).execute().use { resp ->
                    val raw = resp.body.string()
                    val parsed = runCatching {
                        json.decodeFromString<ActionOkResponse>(raw)
                    }.getOrNull()
                    if (!resp.isSuccessful || parsed?.ok == false) {
                        val msg = parsed?.message ?: "Ошибка действия (${resp.code})"
                        _lastError.value = msg
                        throw IllegalStateException(msg)
                    }
                    _lastError.value = null
                }
            }
        }
    }
}
