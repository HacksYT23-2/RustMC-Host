package dev.rustmchost

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.io.File

object RustMcEventNotifications {
    fun post(context: Context, profileId: String, title: String, message: String) {
        if (!profileId.matches(Regex("[a-z0-9_-]{1,32}"))) return
        val safeTitle = title.take(80)
        val safeMessage = message.replace('\n', ' ').take(400)
        try {
            val eventFile = File(context.filesDir, "servers/$profileId/.rustmc-events.log")
            eventFile.parentFile?.mkdirs()
            eventFile.appendText("${System.currentTimeMillis()} | $safeTitle | $safeMessage\n")

            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        "mcserver-events",
                        "Minecraft server and backup events",
                        NotificationManager.IMPORTANCE_DEFAULT
                    )
                )
            }
            val openApp = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra("profileId", profileId)
            }
            val pending = PendingIntent.getActivity(
                context,
                profileId.hashCode() xor safeTitle.hashCode(),
                openApp,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(context, "mcserver-events")
            } else {
                Notification.Builder(context)
            }
            val notificationId = 3000 + (profileId.hashCode() and 0x3ff) +
                (safeTitle.hashCode() and 0x3ff)
            manager.notify(
                notificationId,
                builder.setContentTitle("RustMC Host · $safeTitle")
                    .setContentText("$profileId: $safeMessage")
                    .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                    .setContentIntent(pending)
                    .setAutoCancel(true)
                    .build()
            )
        } catch (_: SecurityException) {
            // Event history is still persisted when Android notification permission is denied.
        } catch (_: Exception) { }
    }
}
