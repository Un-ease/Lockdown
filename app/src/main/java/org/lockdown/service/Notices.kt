package org.lockdown.service

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.telephony.SmsManager
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.lockdown.R
import org.lockdown.core.schedule.local
import org.lockdown.enforce.Frame

fun Long.hm(zone: ZoneId = ZoneId.systemDefault()): String = local(zone).format(DateTimeFormatter.ofPattern("HH:mm"))
fun Context.status(f: Frame?) = when {
    f == null -> getString(R.string.starting)
    f.until == null -> getString(R.string.idle)
    else -> getString(if (f.on) R.string.active else R.string.free, f.until.hm(f.zone))
}

fun Context.mainIntent(page: String = "Home") = Intent().setClassName(this, "org.lockdown.ui.MainActivity")
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra("page", page)

fun Context.openIntent(page: String = "Home"): PendingIntent =
    PendingIntent.getActivity(this, page.hashCode(), mainIntent(page), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

object Notices {
    fun base(c: Context, message: String, loud: Boolean = false): Notification.Builder {
        val id = if (loud) "health" else "focus"
        val channel = NotificationChannel(
            id,
            c.getString(if (loud) R.string.warnings else R.string.status),
            if (loud) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_LOW
        )
        channel.setShowBadge(false)
        c.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        return Notification.Builder(c, id).setSmallIcon(R.drawable.ic_lock).setContentTitle(message)
            .setContentIntent(c.openIntent()).setOnlyAlertOnce(true).setShowWhen(false)
    }

    fun status(c: Context, frame: Frame?): Notification {
        val pi = PendingIntent.getBroadcast(c, 30, Intent(c, Tick::class.java).setAction("focus30"), PendingIntent.FLAG_IMMUTABLE)
        return base(c, c.status(frame)).setOngoing(true)
            .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, c.getString(R.string.focus30), pi).build())
            .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, c.getString(R.string.open), c.openIntent()).build()).build()
    }

    fun send(c: Context, id: Int, n: Notification) {
        if (Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            c.getSystemService(NotificationManager::class.java).notify(id, n)
        }
    }

    fun warn(c: Context, access: Boolean = false) {
        val intent = if (access) {
            PendingIntent.getActivity(
                c,
                8,
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            c.openIntent("Health")
        }
        send(
            c,
            2,
            base(c, c.getString(R.string.missing), true).setContentText(c.getString(R.string.check))
                .setContentIntent(intent).setOngoing(true).build()
        )
    }

    fun sms(c: Context, number: String, message: Int) {
        if (number.isEmpty() || c.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) return
        runCatching {
            val sms = if (Build.VERSION.SDK_INT >= 31) c.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
            sms.sendTextMessage(number, null, c.getString(message), null, null)
        }.onFailure { warn(c) }
    }
}
