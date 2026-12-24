package com.moneylens.app.ui.screens.savings

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.moneylens.app.R
import java.time.LocalDateTime
import java.time.ZoneId

/** A generic local reminder. It contains no account or financial data. */
object SavingsReminder {
    private const val PREFS = "moneylens_savings_reminder"
    private const val ENABLED = "enabled"
    private const val HOUR = "hour"
    private const val MINUTE = "minute"
    private const val CHANNEL = "savings_daily"
    fun enabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false)
    fun hour(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(HOUR, 20)
    fun minute(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(MINUTE, 0)
    fun set(context: Context, enabled: Boolean, hour: Int, minute: Int) {
        require(hour in 0..23 && minute in 0..59)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(ENABLED, enabled).putInt(HOUR, hour).putInt(MINUTE, minute).apply()
        schedule(context)
    }
    fun schedule(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val intent = Intent(context, SavingsReminderReceiver::class.java)
        val pending = PendingIntent.getBroadcast(context, 2102, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.cancel(pending)
        if (!enabled(context)) return
        val now = LocalDateTime.now()
        var next = now.toLocalDate().atTime(hour(context), minute(context))
        if (!next.isAfter(now)) next = next.plusDays(1)
        manager.setInexactRepeating(AlarmManager.RTC_WAKEUP,
            next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            AlarmManager.INTERVAL_DAY, pending)
    }
    fun notify(context: Context) {
        if (!enabled(context)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Mục tiêu tiết kiệm", NotificationManager.IMPORTANCE_DEFAULT))
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        manager.notify(2102, NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Mục tiêu tiết kiệm")
            .setContentText("Hôm nay bạn có thể dành một khoản nhỏ cho mục tiêu của mình.")
            .setAutoCancel(true).build())
    }
}

class SavingsReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) { SavingsReminder.notify(context) }
}

class SavingsReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_TIME_CHANGED || intent.action == Intent.ACTION_TIMEZONE_CHANGED) SavingsReminder.schedule(context)
    }
}
