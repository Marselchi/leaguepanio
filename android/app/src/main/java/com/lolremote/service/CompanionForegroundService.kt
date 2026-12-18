package com.lolremote.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.lolremote.MainActivity
import com.lolremote.data.network.ConnectionManager
import com.lolremote.data.network.ConnectionState
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class CompanionForegroundService : Service() {

    @Inject
    lateinit var connectionManager: ConnectionManager

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watchJob: Job? = null
    private var lastAlertedPhase: String? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            _isRunning.value = false
            stopSelf()
            return START_NOT_STICKY
        }
        _isRunning.value = true

        val initialNotification = buildStatusNotification("Наблюдение за очередью", "Подключение к ПК...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                STATUS_NOTIFICATION_ID,
                initialNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(STATUS_NOTIFICATION_ID, initialNotification)
        }

        if (watchJob == null) {
            watchJob = serviceScope.launch {
                combine(
                    connectionManager.connectionState,
                    connectionManager.snapshot
                ) { conn, snap -> conn to snap }
                    .collect { (conn, snap) ->
                        val phase = snap?.gameflowPhase ?: "None"
                        if (phase in STOP_WATCH_PHASES) {
                            stopSelf()
                            return@collect
                        }

                        val isReadyCheck = phase == "ReadyCheck" ||
                            snap?.readyCheck?.state.equals("InProgress", ignoreCase = true)

                        val title = when (conn) {
                            is ConnectionState.Connected -> if (isReadyCheck) {
                                "Luxcceptor — Матч найден!"
                            } else {
                                "Наблюдение за очередью — $phase"
                            }
                            is ConnectionState.SearchingLan -> "Поиск ПК по Wi-Fi..."
                            is ConnectionState.Connecting -> "Подключение к ПК..."
                            is ConnectionState.Disconnected -> "Отключено: ${conn.reason}"
                            ConnectionState.Unpaired -> "Не привязан"
                        }
                        val body = when {
                            isReadyCheck -> "МАТЧ НАЙДЕН! Нажмите, чтобы принять или отклонить."
                            phase == "Matchmaking" -> "Ожидание найденного матча..."
                            phase == "ChampSelect" -> "Выбор чемпиона"
                            else -> if (snap?.lcuConnected == true) "Клиент League подключён" else "Ожидание клиента League"
                        }

                        val nm = getSystemService(NotificationManager::class.java)
                        nm.notify(STATUS_NOTIFICATION_ID, buildStatusNotification(title, body))

                        if (isReadyCheck && lastAlertedPhase != "ReadyCheck") {
                            triggerReadyCheckAlert()
                        } else if (!isReadyCheck && lastAlertedPhase == "ReadyCheck") {
                            nm.cancel(READY_CHECK_NOTIFICATION_ID)
                        }
                        lastAlertedPhase = if (isReadyCheck) "ReadyCheck" else phase
                    }
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        _isRunning.value = false
        watchJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannels() {
        val nm = getSystemService(NotificationManager::class.java)

        val statusChannel = NotificationChannel(
            STATUS_CHANNEL_ID,
            "Статус наблюдения за очередью",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Поддерживает LAN-подключение в фоне во время поиска игры и выбора чемпиона"
        }
        nm.createNotificationChannel(statusChannel)

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val matchChannel = NotificationChannel(
            MATCH_FOUND_CHANNEL_ID,
            "Уведомления о найденном матче",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Срочные уведомления при срабатывании проверки готовности"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 350, 180, 450, 180, 600)
            setSound(soundUri, audioAttrs)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(matchChannel)
    }

    private fun buildStatusNotification(title: String, body: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, CompanionForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, STATUS_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Стоп", stopIntent)
            .build()
    }

    private fun triggerReadyCheckAlert() {
        val fullScreenIntent = PendingIntent.getActivity(
            this,
            2,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, MATCH_FOUND_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Матч найден!")
            .setContentText("Нажмите, чтобы принять или отклонить проверку готовности.")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(fullScreenIntent)
            .setFullScreenIntent(fullScreenIntent, true)
            .build()

        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(READY_CHECK_NOTIFICATION_ID, notification)

        vibrateAlert()
    }

    private fun vibrateAlert() {
        val effect = VibrationEffect.createWaveform(longArrayOf(0, 350, 180, 450, 180, 600), -1)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = getSystemService(VibratorManager::class.java)
            vm?.defaultVibrator?.vibrate(effect)
        } else {
            @Suppress("DEPRECATION")
            val v = getSystemService(Vibrator::class.java)
            v?.vibrate(effect)
        }
    }

    companion object {
        const val STATUS_CHANNEL_ID = "QUEUE_WATCH_STATUS"
        const val MATCH_FOUND_CHANNEL_ID = "MATCH_FOUND_CHANNEL"
        const val STATUS_NOTIFICATION_ID = 1001
        const val READY_CHECK_NOTIFICATION_ID = 1002
        const val ACTION_STOP = "com.lolremote.STOP_WATCH"

        private val STOP_WATCH_PHASES = setOf("Loading", "GameStart", "InProgress", "Reconnect")

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, CompanionForegroundService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CompanionForegroundService::class.java))
        }
    }
}
