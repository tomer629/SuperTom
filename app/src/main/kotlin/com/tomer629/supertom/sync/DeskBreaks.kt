package com.tomer629.supertom.sync

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.*
import com.tomer629.supertom.*
import com.tomer629.supertom.R
import com.tomer629.supertom.data.local.BreakStatus
import kotlinx.coroutines.*
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

private const val CHANNEL = "movement"
private const val NOTICE = 81

fun schedule(context: Context) {
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        "wellness", ExistingPeriodicWorkPolicy.KEEP,
        PeriodicWorkRequestBuilder<WellnessWorker>(15, TimeUnit.MINUTES).build()
    )
}

fun scheduleSnooze(context: Context) {
    WorkManager.getInstance(context).enqueueUniqueWork("desk-snooze", ExistingWorkPolicy.REPLACE,
        OneTimeWorkRequestBuilder<WellnessWorker>().setInitialDelay(30, TimeUnit.MINUTES).build())
}

class WellnessWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as SuperApp
        val home = app.home
        home.training.initialize()
        val settings = requireNotNull(home.train.settings())
        val now = ZonedDateTime.now()
        val date = now.toLocalDate().toString()
        val work = now.hour in settings.workdayStartHour until settings.workdayEndHour
        val morning = now.hour >= 6 && app.status.getString("morning", null) != date
        if (morning || work) {
            try {
                if (app.garmin.configured()) {
                    val snapshot = home.snapshot(now.toLocalDate())
                    val full = morning || app.garmin.needsMorningBackfill(now.toLocalDate(), snapshot)
                    app.garmin.sync(home, full, onlyBackfillReadiness = !morning)
                    app.status.edit().apply {
                        if (morning) putString("morning", date)
                        putBoolean("offline", false)
                    }.apply()
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { app.status.edit().putBoolean("offline", true).apply() }
        }
        val today = home.today()
        if (today.due && home.train.active()?.deskMinutes == null) remind(app, settings.displayName, today.breaks + 1, today.season.dailyDeskBreakTarget)
        else dismiss(app)
        app.changed()
        return Result.success()
    }
}

fun dismiss(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(NOTICE)

private fun remind(context: Context, brand: String, number: Int, goal: Int) {
    if (Build.VERSION.SDK_INT >= 33 &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(NotificationChannel(CHANNEL, "Desk breaks", NotificationManager.IMPORTANCE_DEFAULT))
    val issued = System.currentTimeMillis()
    val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    fun action(status: BreakStatus, label: String): Notification.Action {
        val intent = Intent(context, BreakReceiver::class.java).setAction(status.name).putExtra("issued", issued)
        val pending = PendingIntent.getBroadcast(context, status.ordinal, intent, flags)
        return Notification.Action.Builder(null, label, pending).build()
    }
    val notice = Notification.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_break).setContentTitle("$brand  •  Desk break $number/$goal")
        .setContentText("20 Band Pullaparts").setOnlyAlertOnce(true).setAutoCancel(true)
        .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), flags))
        .addAction(action(BreakStatus.COMPLETED, "Done")).addAction(action(BreakStatus.SNOOZED, "Snooze 30m"))
        .build()
    manager.notify(NOTICE, notice)
}

class BreakReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = when (intent.action) {
            "COMPLETED" -> BreakStatus.COMPLETED
            "SNOOZED" -> BreakStatus.SNOOZED
            else -> return
        }
        val app = context.applicationContext as SuperApp
        val issued = intent.getLongExtra("issued", 0)
        if (issued <= 0) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                app.home.training.initialize()
                val points = app.home.recordBreak(status, System.currentTimeMillis(), issued)
                dismiss(context)
                if (status == BreakStatus.SNOOZED) scheduleSnooze(app)
                if (points > 0) withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(context, "+%.1f pts".format(points), android.widget.Toast.LENGTH_SHORT).show()
                }
                app.changed()
            } finally { pending?.finish() }
        }
    }
}
