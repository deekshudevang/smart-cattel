package com.example.smartcattle.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.smartcattle.MainActivity
import com.example.smartcattle.R
import com.example.smartcattle.util.NotificationHelper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Foreground service that maintains a local-network WebSocket connection to the Smart Cattle
 * backend so abnormal vital alerts reach the notification bar when the app is backgrounded,
 * closed, or the device screen is locked.
 *
 * Limitations documented explicitly:
 * - LAN-scoped: connects to ws://<ip>:<port>; off-Wi-Fi delivery requires a cloud relay or FCM.
 * - Android 15 (API 35) enforces a 6-hour/24h quota on foregroundServiceType="dataSync".
 *   onTimeout() stops gracefully before ForegroundServiceDidNotStopInTimeException is thrown.
 */
class CattleMonitorService : Service() {

    companion object {
        const val EXTRA_IP = "extra_ip"
        const val EXTRA_PORT = "extra_port"
        private const val TAG = "CattleMonitorService"
        private const val TIMEOUT_NOTICE_ID = 9002

        fun start(context: Context, ip: String, port: String) {
            val intent = Intent(context, CattleMonitorService::class.java).apply {
                putExtra(EXTRA_IP, ip.trim())
                putExtra(EXTRA_PORT, port.trim())
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to start foreground service: ${e.message}")
            }
        }
    }

    private val client = OkHttpClient.Builder()
        .pingInterval(15, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private var webSocket: WebSocket? = null
    private var currentIp: String = "192.168.1.4"
    private var currentPort: String = "8000"
    private var isConnected = false
    private var reconnectAttempt = 0
    private var isDestroyed = false

    private val handler = Handler(Looper.getMainLooper())
    private val reconnectRunnable = Runnable { connectWebSocket() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.createNotificationChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences("smart_cattle_prefs", Context.MODE_PRIVATE)
        val ip = intent?.getStringExtra(EXTRA_IP)?.takeIf { it.isNotBlank() }
            ?: prefs.getString("backend_ip", "192.168.1.4")
            ?: "192.168.1.4"
        val port = intent?.getStringExtra(EXTRA_PORT)?.takeIf { it.isNotBlank() }
            ?: prefs.getString("backend_port", "8000")
            ?: "8000"

        val notification = NotificationHelper.buildMonitorServiceNotification(
            context = this,
            serverHost = "$ip:$port",
            isConnected = isConnected
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NotificationHelper.SERVICE_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NotificationHelper.SERVICE_NOTIFICATION_ID, notification)
        }

        if (ip != currentIp || port != currentPort || webSocket == null) {
            currentIp = ip
            currentPort = port
            reconnectAttempt = 0
            connectWebSocket()
        }

        return START_STICKY
    }

    /**
     * Android 14/15 dataSync foreground service time limit handler (~6 hours per 24h window).
     * Stops cleanly so Android does not crash the app with ForegroundServiceDidNotStopInTimeException.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Android foreground dataSync timeout reached (fgsType=$fgsType); stopping gracefully.")
        isDestroyed = true
        handler.removeCallbacks(reconnectRunnable)
        webSocket?.cancel()
        if (NotificationHelper.hasNotificationPermission(this)) {
            val launchIntent = Intent(this, MainActivity::class.java)
            val pi = PendingIntent.getActivity(
                this, TIMEOUT_NOTICE_ID, launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notice = NotificationCompat.Builder(this, NotificationHelper.WARNING_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_cattle_alert)
                .setContentTitle("Background monitoring paused (OS limit)")
                .setContentText("Android 15 6-hour dataSync limit reached. Tap to reopen Smart cattel.")
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            try {
                NotificationManagerCompat.from(this).notify(TIMEOUT_NOTICE_ID, notice)
            } catch (_: SecurityException) {}
        }
        stopSelf(startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // Schedule a lightweight restart attempt when user swipes app from recents (best effort; OEM-dependent)
        try {
            val restartIntent = Intent(applicationContext, CattleMonitorService::class.java).apply {
                putExtra(EXTRA_IP, currentIp)
                putExtra(EXTRA_PORT, currentPort)
            }
            val pendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(
                    applicationContext, 1001, restartIntent,
                    PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                PendingIntent.getService(
                    applicationContext, 1001, restartIntent,
                    PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            val alarmManager = getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            alarmManager?.set(
                AlarmManager.ELAPSED_REALTIME,
                SystemClock.elapsedRealtime() + 2_000L,
                pendingIntent
            )
        } catch (e: Exception) {
            Log.d(TAG, "Task-removed restart scheduling skipped by OS: ${e.message}")
        }
    }

    private fun connectWebSocket() {
        if (isDestroyed) return
        handler.removeCallbacks(reconnectRunnable)
        webSocket?.cancel()

        val wsUrl = "ws://$currentIp:$currentPort/ws/cattle/CATTLE-ALL"
        val request = Request.Builder().url(wsUrl).build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                isConnected = true
                reconnectAttempt = 0
                updateServiceNotification()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.trim() == "ping") {
                    webSocket.send("pong")
                    return
                }
                handleTelemetryPayload(text)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                isConnected = false
                updateServiceNotification()
                scheduleReconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                isConnected = false
                updateServiceNotification()
                scheduleReconnect()
            }
        })
    }

    private fun updateServiceNotification() {
        try {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            mgr.notify(
                NotificationHelper.SERVICE_NOTIFICATION_ID,
                NotificationHelper.buildMonitorServiceNotification(
                    context = this,
                    serverHost = "$currentIp:$currentPort",
                    isConnected = isConnected
                )
            )
        } catch (_: Exception) {}
    }

    private fun scheduleReconnect() {
        if (isDestroyed) return
        handler.removeCallbacks(reconnectRunnable)
        val delayMs = minOf(30_000L, 2_000L * (1L shl minOf(reconnectAttempt, 4)))
        reconnectAttempt++
        handler.postDelayed(reconnectRunnable, delayMs)
    }

    private fun handleTelemetryPayload(raw: String) {
        try {
            val envelope = JSONObject(raw)
            val eventType = envelope.optString("event_type", "")
            val payload = envelope.optJSONObject("payload") ?: envelope

            val abnormalEvents = payload.optJSONArray("abnormal_events")
                ?: envelope.optJSONArray("abnormal_events")
            val cattleId = (payload.optString("cattle_id")
                .ifEmpty { envelope.optString("cattle_id") })
                .trim().uppercase().ifEmpty { "CATTLE-001" }
            val cattleName = payload.optString("cattle_name", cattleId).ifEmpty { cattleId }

            if (abnormalEvents != null && abnormalEvents.length() > 0) {
                for (i in 0 until abnormalEvents.length()) {
                    val ev = abnormalEvents.optJSONObject(i) ?: continue
                    val sensorKey = ev.optString("sensor_key", ev.optString("sensor", "vital"))
                    val sensorName = ev.optString("sensor_name", sensorKey)
                    val currentValue = ev.optString("current_value", ev.optString("value", "Abnormal"))
                    val expectedRange = ev.optString("expected_range", "Normal bounds")
                    val severity = ev.optString("severity", "WARNING")

                    NotificationHelper.showAbnormalNotification(
                        context = this,
                        notificationId = cattleId.hashCode() + sensorKey.hashCode(),
                        cattleId = cattleId,
                        cattleName = cattleName,
                        sensorName = sensorName,
                        currentValue = currentValue,
                        expectedRange = expectedRange,
                        severity = severity,
                        sensorKey = sensorKey
                    )
                }
            }

            if (eventType == "sensor_update" || payload.optString("type") == "sensor_update") {
                val health = payload.optJSONObject("health")
                if (health != null) {
                    listOf("spo2", "heart_rate", "temperature", "ph", "mems", "weight", "ldr").forEach { key ->
                        val status = health.optJSONObject(key)?.optString("status", "normal")
                        if (status == "normal") {
                            NotificationHelper.showRecoveryNotification(
                                context = this,
                                notificationId = cattleId.hashCode() + key.hashCode(),
                                cattleId = cattleId,
                                cattleName = cattleName,
                                sensorName = key.replace('_', ' ').uppercase(),
                                sensorKey = key
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Ignored non-JSON or malformed WS message: ${e.message}")
        }
    }

    override fun onDestroy() {
        isDestroyed = true
        handler.removeCallbacks(reconnectRunnable)
        webSocket?.cancel()
        super.onDestroy()
    }
}
