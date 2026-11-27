package com.example.smartcattle.util

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.smartcattle.MainActivity
import com.example.smartcattle.R
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object NotificationHelper {
    // Legacy channel kept for backward compatibility
    const val CHANNEL_ID = "smart_cattle_abnormal_channel"
    const val CRITICAL_CHANNEL_ID = "smart_cattle_critical_alerts"
    const val WARNING_CHANNEL_ID = "smart_cattle_warning_alerts"
    const val SERVICE_CHANNEL_ID = "smart_cattle_monitor_service"

    const val SERVICE_NOTIFICATION_ID = 9001

    // Cross-layer deduplication shared across Activity WebSocket & Foreground Service WebSocket
    private val activeAbnormalConditions = ConcurrentHashMap<String, String>()

    internal fun resetDeduplicationForTesting() {
        activeAbnormalConditions.clear()
    }

    /**
     * Thread-safe gate preventing duplicate system-bar notifications when both
     * MainActivity WebSocket and CattleMonitorService WebSocket process the same event.
     * Allows re-notification only if a condition newly becomes abnormal or escalates to CRITICAL.
     */
    internal fun shouldEmitAbnormalNotification(
        cattleId: String,
        sensorKey: String,
        severity: String
    ): Boolean {
        val key = "${cattleId.trim().uppercase(Locale.US)}:${sensorKey.trim().lowercase(Locale.US)}"
        val normalizedSeverity = severity.trim().uppercase(Locale.US)
        val prev = activeAbnormalConditions[key]
        if (prev == null) {
            val raced = activeAbnormalConditions.putIfAbsent(key, normalizedSeverity)
            return raced == null
        }
        val escalatedToCritical = (normalizedSeverity == "CRITICAL" || normalizedSeverity == "HIGH") &&
            prev != "CRITICAL" && prev != "HIGH"
        if (escalatedToCritical) {
            activeAbnormalConditions[key] = normalizedSeverity
            return true
        }
        return false
    }

    internal fun markConditionRecovered(cattleId: String, sensorKey: String): Boolean {
        val key = "${cattleId.trim().uppercase(Locale.US)}:${sensorKey.trim().lowercase(Locale.US)}"
        return activeAbnormalConditions.remove(key) != null
    }

    fun createNotificationChannel(context: Context) {
        createNotificationChannels(context)
    }

    fun createNotificationChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val criticalChannel = NotificationChannel(
                CRITICAL_CHANNEL_ID,
                "Critical Cattle Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Urgent alerts for critical vital signs, falls, and severe health risks"
                enableLights(true)
                lightColor = Color.RED
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 500, 200, 500)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }

            val warningChannel = NotificationChannel(
                WARNING_CHANNEL_ID,
                "Cattle Health Warnings",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Health threshold warnings for temperature, heart rate, SpO2, pH, and activity"
                enableLights(true)
                lightColor = Color.YELLOW
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }

            val serviceChannel = NotificationChannel(
                SERVICE_CHANNEL_ID,
                "Live Background Monitoring",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps real-time cow health alert monitoring active in the background"
                setShowBadge(false)
            }

            notificationManager.createNotificationChannels(
                listOf(criticalChannel, warningChannel, serviceChannel)
            )
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    fun buildMonitorServiceNotification(
        context: Context,
        serverHost: String,
        isConnected: Boolean
    ): Notification {
        createNotificationChannels(context)

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val statusText = if (isConnected) {
            "Live stream active ($serverHost)"
        } else {
            "Connecting to monitor ($serverHost)"
        }

        return NotificationCompat.Builder(context, SERVICE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_cattle_alert)
            .setContentTitle("Smart cattel Monitoring")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pendingIntent)
            .build()
    }

    fun showAbnormalNotification(
        context: Context,
        notificationId: Int,
        cattleId: String,
        cattleName: String,
        sensorName: String,
        currentValue: String,
        expectedRange: String,
        severity: String,
        sensorKey: String = sensorName,
        bypassDeduplication: Boolean = false
    ): Boolean {
        if (!hasNotificationPermission(context)) {
            return false
        }

        if (!bypassDeduplication && !shouldEmitAbnormalNotification(cattleId, sensorKey, severity)) {
            return false
        }

        createNotificationChannels(context)

        val isCritical = severity.equals("CRITICAL", ignoreCase = true) ||
            severity.equals("HIGH", ignoreCase = true)
        val channelId = if (isCritical) CRITICAL_CHANNEL_ID else WARNING_CHANNEL_ID

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("cattle_id", cattleId)
            putExtra("target_screen", "COW_PROFILE")
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = "[$severity] $cattleName ($cattleId)"
        val content = "$sensorName: $currentValue (Expected: $expectedRange)"

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_cattle_alert)
            .setContentTitle(title)
            .setContentText(content)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("$content\nTap to view cow vitals and recommended action.")
            )
            .setPriority(
                if (isCritical) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT
            )
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setColor(if (isCritical) Color.parseColor("#D32F2F") else Color.parseColor("#EF6C00"))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        return try {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun showRecoveryNotification(
        context: Context,
        notificationId: Int,
        cattleId: String,
        cattleName: String,
        sensorName: String,
        sensorKey: String = sensorName
    ) {
        val wasActive = markConditionRecovered(cattleId, sensorKey)
        clearNotification(context, notificationId)
        if (!wasActive || !hasNotificationPermission(context)) return

        createNotificationChannels(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("cattle_id", cattleId)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, WARNING_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_cattle_alert)
            .setContentTitle("RECOVERED: $cattleName ($cattleId)")
            .setContentText("$sensorName returned to normal range")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setTimeoutAfter(15_000L)
            .setContentIntent(pendingIntent)

        try {
            NotificationManagerCompat.from(context).notify(notificationId + 10000, builder.build())
        } catch (_: SecurityException) {}
    }

    fun clearNotification(context: Context, notificationId: Int) {
        try {
            NotificationManagerCompat.from(context).cancel(notificationId)
        } catch (_: Exception) {}
    }

    fun showTestNotification(context: Context): Boolean {
        return showAbnormalNotification(
            context = context,
            notificationId = 8888,
            cattleId = "CATTLE-001",
            cattleName = "Test Cow Alert",
            sensorName = "Temperature",
            currentValue = "40.5°C",
            expectedRange = "38.0°C - 39.3°C",
            severity = "CRITICAL",
            sensorKey = "test_alert",
            bypassDeduplication = true
        )
    }
}
