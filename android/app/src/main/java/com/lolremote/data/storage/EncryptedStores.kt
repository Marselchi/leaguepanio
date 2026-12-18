package com.lolremote.data.storage

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.tink.AeadSerializer
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

@Serializable
data class PairedServerConfig(
    val serverId: String,
    val serverName: String,
    val lastIp: String,
    val port: Int,
    val fp: String,
    val deviceId: String,
    val authToken: String
)

@Serializable
data class PairedServerState(
    val server: PairedServerConfig? = null
)

@Serializable
data class LocalRunePreset(
    val id: String,
    val name: String,
    val primaryStyleId: Int,
    val subStyleId: Int,
    val selectedPerkIds: List<Int>,
    val updatedAtMs: Long
)

@Serializable
data class RunePresetListState(
    val presets: List<LocalRunePreset> = emptyList()
)

private class JsonSerializer<T>(
    private val json: Json,
    private val serializer: kotlinx.serialization.KSerializer<T>,
    override val defaultValue: T
) : Serializer<T> {
    override suspend fun readFrom(input: InputStream): T {
        val text = input.readBytes().toString(StandardCharsets.UTF_8)
        if (text.isBlank()) return defaultValue
        return try {
            json.decodeFromString(serializer, text)
        } catch (e: Exception) {
            throw CorruptionException("Failed to decode JSON store", e)
        }
    }

    override suspend fun writeTo(t: T, output: OutputStream) {
        val text = json.encodeToString(serializer, t)
        output.write(text.toByteArray(StandardCharsets.UTF_8))
    }
}

object TinkStoreHelper {
    @Volatile
    private var initialized = false

    fun getOrCreateAead(context: Context): Aead {
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    AeadConfig.register()
                    initialized = true
                }
            }
        }

        val keysetHandle = AndroidKeysetManager.Builder()
            .withSharedPref(
                context.applicationContext,
                "lolremote_tink_keyset",
                "lolremote_tink_prefs"
            )
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri("android-keystore://lolremote_master_key")
            .build()
            .keysetHandle

        return keysetHandle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }
}

class PairedServerStore(
    context: Context,
    json: Json
) {
    private val aead = TinkStoreHelper.getOrCreateAead(context)
    private val dataStore: DataStore<PairedServerState> = DataStoreFactory.create(
        serializer = AeadSerializer(
            aead = aead,
            wrappedSerializer = JsonSerializer(
                json = json,
                serializer = PairedServerState.serializer(),
                defaultValue = PairedServerState()
            ),
            associatedData = "lolremote-paired-server".toByteArray(StandardCharsets.UTF_8)
        ),
        corruptionHandler = ReplaceFileCorruptionHandler { PairedServerState() },
        produceFile = { File(context.filesDir, "datastore/paired_server.enc") }
    )

    val serverFlow: Flow<PairedServerConfig?> = dataStore.data.map { it.server }

    suspend fun saveServer(config: PairedServerConfig) {
        dataStore.updateData { PairedServerState(server = config) }
    }

    suspend fun updateLastIp(ip: String, port: Int) {
        dataStore.updateData { current ->
            val srv = current.server ?: return@updateData current
            PairedServerState(server = srv.copy(lastIp = ip, port = port))
        }
    }

    suspend fun clear() {
        dataStore.updateData { PairedServerState(server = null) }
    }
}

class RunePresetStore(
    context: Context,
    json: Json
) {
    private val aead = TinkStoreHelper.getOrCreateAead(context)
    private val dataStore: DataStore<RunePresetListState> = DataStoreFactory.create(
        serializer = AeadSerializer(
            aead = aead,
            wrappedSerializer = JsonSerializer(
                json = json,
                serializer = RunePresetListState.serializer(),
                defaultValue = RunePresetListState()
            ),
            associatedData = "lolremote-rune-presets".toByteArray(StandardCharsets.UTF_8)
        ),
        corruptionHandler = ReplaceFileCorruptionHandler { RunePresetListState() },
        produceFile = { File(context.filesDir, "datastore/rune_presets.enc") }
    )

    val presetsFlow: Flow<List<LocalRunePreset>> = dataStore.data.map { it.presets }

    suspend fun savePreset(preset: LocalRunePreset) {
        dataStore.updateData { current ->
            val filtered = current.presets.filterNot { it.id == preset.id }
            RunePresetListState(presets = listOf(preset) + filtered)
        }
    }

    suspend fun deletePreset(id: String) {
        dataStore.updateData { current ->
            RunePresetListState(presets = current.presets.filterNot { it.id == id })
        }
    }
}
