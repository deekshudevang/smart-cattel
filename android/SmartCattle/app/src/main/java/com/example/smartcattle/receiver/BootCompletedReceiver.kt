package com.example.smartcattle.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.smartcattle.BuildConfig
import com.example.smartcattle.service.CattleMonitorService
import com.example.smartcattle.util.NotificationHelper

/**
 * Restarts background cattle health alert monitoring after device reboot or app update.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            NotificationHelper.createNotificationChannels(context)
            if (NotificationHelper.hasNotificationPermission(context)) {
                val prefs = context.getSharedPreferences("smart_cattle_prefs", Context.MODE_PRIVATE)
                val ip = prefs.getString("backend_ip", BuildConfig.DEV_LAN_IP) ?: BuildConfig.DEV_LAN_IP
                val port = prefs.getString("backend_port", "8000") ?: "8000"
                if (ip.isNotBlank()) {
                    CattleMonitorService.start(context, ip, port)
                }
            }
        }
    }
}
